package com.marketai.backend.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.SyncLogger;
import com.marketai.backend.ai.datasource.custom.CustomFileParser;
import com.marketai.backend.ai.datasource.custom.ParsedFile;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.dto.datasource.CustomUploadRequest;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.entity.Project;
import com.marketai.backend.entity.TrendData;
import com.marketai.backend.mapper.DataSourceMapper;
import com.marketai.backend.mapper.ProjectMapper;
import com.marketai.backend.mapper.TrendDataMapper;
import com.marketai.backend.service.CustomDataSourceService;
import com.marketai.backend.vo.datasource.CustomParseResultVO;
import com.marketai.backend.vo.datasource.CustomUploadResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 自定义上传服务实现。
 * <p>
 * 文件解析委托给 {@link CustomFileParser} 策略集合；本类负责列映射校验、项目归属校验、
 * 逐行数值/日期校验，并批量写入 {@code trend_data}。非法行不阻断整批导入。
 */
@Service
@RequiredArgsConstructor
public class CustomDataSourceServiceImpl implements CustomDataSourceService {

    private static final long MAX_FILE_SIZE = 10L * 1024 * 1024;
    private static final String SOURCE_CODE = "custom_upload";
    private static final String METRIC_TYPE = "custom_metric";
    private static final int PREVIEW_LIMIT = 10;
    private static final int BATCH_SIZE = 500;
    private static final int MAX_ERRORS = 100;
    private static final int MAX_KEYWORD_LENGTH = 100;
    /** 列数上限（与各文件解析器保持一致，作为防御性校验） */
    private static final int MAX_COLUMNS = 200;
    /** 数值字符串长度上限，避免构造超大 BigInteger 造成内存放大 */
    private static final int MAX_NUMERIC_LENGTH = 64;
    private static final int VALUE_SCALE = 2;
    /** 适配 DECIMAL(15,2)：绝对值必须小于 10^13 */
    private static final BigDecimal VALUE_ABS_LIMIT = new BigDecimal("10000000000000");

    private static final List<String> REQUIRED_MAPPING_KEYS = List.of("keyword", "value", "date");

    private static final List<DateTimeFormatter> DATE_FORMATTERS = List.of(
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("uuuu/MM/dd").withResolverStyle(ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("uuuu/M/d").withResolverStyle(ResolverStyle.STRICT));
    private static final DateTimeFormatter DATE_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT);

    private final ProjectMapper projectMapper;
    private final DataSourceMapper dataSourceMapper;
    private final TrendDataMapper trendDataMapper;
    private final ObjectMapper objectMapper;
    private final List<CustomFileParser> parsers;
    private final SyncLogger syncLogger;

    @Override
    public CustomParseResultVO parse(MultipartFile file) {
        validateFile(file);
        ParsedFile parsed = parseFile(file);

        List<Map<String, String>> rows = parsed.getRows() == null ? List.of() : parsed.getRows();
        CustomParseResultVO vo = new CustomParseResultVO();
        vo.setFileType(parsed.getFileType());
        vo.setColumns(parsed.getColumns());
        vo.setPreview(rows.stream().limit(PREVIEW_LIMIT).toList());
        vo.setTotalRows(parsed.getTotalRows());
        return vo;
    }

    @Override
    public CustomUploadResultVO upload(Long userId, Long projectId, MultipartFile file,
                                       String columnMappingJson) {
        // 列映射先校验，避免无效请求继续读取文件或访问数据库
        CustomUploadRequest request = parseColumnMapping(projectId, columnMappingJson);
        validateFile(file);

        Project project = projectMapper.selectById(projectId);
        if (project == null) {
            throw new BusinessException(ResultCode.PROJECT_NOT_FOUND);
        }
        if (!Objects.equals(project.getUserId(), userId)) {
            throw new BusinessException(ResultCode.PROJECT_FORBIDDEN);
        }

        // 自定义上传不要求全局启用，只要求数据源行存在
        DataSourceInfo source = dataSourceMapper.selectOne(
                new LambdaQueryWrapper<DataSourceInfo>().eq(DataSourceInfo::getCode, SOURCE_CODE));
        if (source == null) {
            throw new BusinessException(ResultCode.DATASOURCE_NOT_FOUND);
        }

        ParsedFile parsed = parseFile(file);
        Map<String, String> mapping = request.getColumnMapping();
        assertMappedColumnsExist(parsed.getColumns(), mapping);

        // 解析与列映射均已通过, 从这里开始记录一条同步日志
        SyncLogger.SyncContext syncContext = syncLogger.start(source.getId(), projectId, "manual");

        List<Map<String, String>> rows = parsed.getRows() == null ? List.of() : parsed.getRows();
        List<CustomUploadResultVO.RowError> errors = new ArrayList<>();
        List<TrendData> batch = new ArrayList<>(BATCH_SIZE);
        LocalDateTime now = LocalDateTime.now();
        int importedRows = 0;
        int invalidRows = 0;

        for (int i = 0; i < rows.size(); i++) {
            int rowNumber = i + 1;
            Map<String, String> row = rows.get(i);

            String keyword = trimToNull(row.get(mapping.get("keyword")));
            if (keyword == null || keyword.length() > MAX_KEYWORD_LENGTH) {
                invalidRows++;
                addError(errors, rowNumber, "keyword 不能为空且长度不能超过 100");
                continue;
            }

            BigDecimal value = parseValue(row.get(mapping.get("value")));
            if (value == null) {
                invalidRows++;
                addError(errors, rowNumber, "value 不是有效数字或超出范围");
                continue;
            }

            LocalDate date = parseDate(row.get(mapping.get("date")));
            if (date == null) {
                invalidRows++;
                addError(errors, rowNumber, "date 格式不正确");
                continue;
            }

            batch.add(TrendData.builder()
                    .projectId(projectId)
                    .keyword(keyword)
                    .source(SOURCE_CODE)
                    .sourceId(source.getId())
                    .metricType(METRIC_TYPE)
                    .value(value)
                    .dataDate(date)
                    .rawData(toJson(row))
                    .confidence(BigDecimal.ONE.setScale(VALUE_SCALE, RoundingMode.HALF_UP))
                    .createdAt(now)
                    .build());

            if (batch.size() >= BATCH_SIZE) {
                importedRows += trendDataMapper.insertIgnoreBatch(batch);
                batch.clear();
            }
        }
        if (!batch.isEmpty()) {
            importedRows += trendDataMapper.insertIgnoreBatch(batch);
        }

        int totalRows = parsed.getTotalRows();
        int skippedRows = Math.max(0, totalRows - importedRows - invalidRows);

        String status;
        if (importedRows == totalRows) {
            // 空文件也属于全部导入成功
            status = "success";
        } else if (importedRows > 0) {
            status = "partial";
        } else {
            status = "failed";
        }
        String errorMessage = "success".equals(status)
                ? null
                : resolveErrorMessage(errors, invalidRows, skippedRows);
        syncLogger.finish(syncContext, importedRows, status, errorMessage);

        CustomUploadResultVO vo = new CustomUploadResultVO();
        vo.setTotalRows(totalRows);
        vo.setImportedRows(importedRows);
        vo.setSkippedRows(skippedRows);
        vo.setInvalidRows(invalidRows);
        vo.setErrors(errors);
        return vo;
    }

    /**
     * 解析并校验列映射 JSON；必须包含非空的 keyword/value/date。
     */
    private CustomUploadRequest parseColumnMapping(Long projectId, String columnMappingJson) {
        if (columnMappingJson == null || columnMappingJson.isBlank()) {
            throw invalid("列映射不能为空");
        }

        Map<String, String> rawMapping;
        try {
            rawMapping = objectMapper.readValue(columnMappingJson, new TypeReference<>() {
            });
        } catch (JsonProcessingException e) {
            throw invalid("列映射 JSON 格式错误");
        }
        if (rawMapping == null) {
            throw invalid("列映射不能为空");
        }

        Map<String, String> mapping = new LinkedHashMap<>();
        for (String key : REQUIRED_MAPPING_KEYS) {
            String column = rawMapping.get(key);
            if (column == null || column.isBlank()) {
                throw invalid("列映射缺少 " + key);
            }
            mapping.put(key, column.trim());
        }

        CustomUploadRequest request = new CustomUploadRequest();
        request.setProjectId(projectId);
        request.setColumnMapping(mapping);
        return request;
    }

    /**
     * 校验映射的列名都存在于文件表头中。
     */
    private void assertMappedColumnsExist(List<String> columns, Map<String, String> mapping) {
        List<String> safeColumns = columns == null ? List.of() : columns;
        for (String key : REQUIRED_MAPPING_KEYS) {
            String column = mapping.get(key);
            if (!safeColumns.contains(column)) {
                throw invalid("列映射对应的列不存在: " + column);
            }
        }
    }

    /**
     * 校验上传文件非空且不超过 10MB。
     */
    private void validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw invalid("文件不能为空");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw invalid("文件超过 10MB");
        }
    }

    /**
     * 按扩展名选择解析器并解析文件；解析异常统一转为 6003。
     */
    private ParsedFile parseFile(MultipartFile file) {
        String filename = file.getOriginalFilename();
        CustomFileParser parser = parsers.stream()
                .filter(candidate -> candidate.supports(filename))
                .findFirst()
                .orElseThrow(() -> invalid("不支持的文件格式，仅支持 csv/xlsx/xls/json"));
        ParsedFile parsed;
        try (InputStream in = file.getInputStream()) {
            parsed = parser.parse(in, filename);
        } catch (IllegalArgumentException e) {
            throw invalid(e.getMessage());
        } catch (IOException e) {
            throw invalid("文件读取失败");
        } catch (RuntimeException e) {
            // POI 对损坏/加密的工作簿会抛运行时异常, 统一按文件不合法处理
            throw invalid("文件解析失败");
        }
        // 解析器已校验列数，这里再做一次防御性校验，避免新增解析器漏检
        if (parsed.getColumns() != null && parsed.getColumns().size() > MAX_COLUMNS) {
            throw invalid("列数超过上限 " + MAX_COLUMNS);
        }
        return parsed;
    }

    /**
     * 数值校验：可解析、四舍五入到两位小数后绝对值 < 10^13。
     */
    private static BigDecimal parseValue(String raw) {
        String text = trimToNull(raw);
        if (text == null || text.length() > MAX_NUMERIC_LENGTH) {
            return null;
        }
        try {
            BigDecimal parsed = new BigDecimal(text);
            // 先按原始值判界：1e999999999 这类极端指数会在 setScale 时分配巨量中间结果
            if (parsed.abs().compareTo(VALUE_ABS_LIMIT) >= 0) {
                return null;
            }
            // 再四舍五入并复查，避免 9999999999999.999 进位后写入 DECIMAL(15,2) 溢出
            BigDecimal value = parsed.setScale(VALUE_SCALE, RoundingMode.HALF_UP);
            if (value.abs().compareTo(VALUE_ABS_LIMIT) >= 0) {
                return null;
            }
            return value;
        } catch (NumberFormatException | ArithmeticException e) {
            // 非法格式或指数导致的溢出/下溢，均按非法值处理，不中断整批导入
            return null;
        }
    }

    /**
     * 日期校验：支持 yyyy-MM-dd、yyyy/MM/dd、yyyy/M/d、yyyy-MM-dd HH:mm:ss；
     * 使用 STRICT 解析，非法日历日期（如 2 月 30 日）不会被自动纠正。
     */
    private static LocalDate parseDate(String raw) {
        String text = trimToNull(raw);
        if (text == null) {
            return null;
        }
        for (DateTimeFormatter formatter : DATE_FORMATTERS) {
            try {
                return LocalDate.parse(text, formatter);
            } catch (DateTimeParseException ignored) {
                // 尝试下一种格式
            }
        }
        try {
            return LocalDateTime.parse(text, DATE_TIME_FORMATTER).toLocalDate();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private void addError(List<CustomUploadResultVO.RowError> errors, int row, String message) {
        if (errors.size() < MAX_ERRORS) {
            errors.add(new CustomUploadResultVO.RowError(row, message));
        }
    }

    /**
     * 同步日志错误摘要：优先取首条行错误，否则按非法/重复行数生成摘要。
     */
    private static String resolveErrorMessage(List<CustomUploadResultVO.RowError> errors,
                                              int invalidRows, int skippedRows) {
        if (!errors.isEmpty()) {
            return errors.get(0).getMessage();
        }
        if (invalidRows > 0) {
            return invalidRows + " 行非法";
        }
        if (skippedRows > 0) {
            return skippedRows + " 行重复被跳过";
        }
        return null;
    }

    /** 原始行序列化为 JSON；序列化失败时保留 null，不影响导入 */
    private String toJson(Map<String, String> row) {
        try {
            return objectMapper.writeValueAsString(row);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ResultCode.DATASOURCE_CONFIG_INVALID.getCode(), message);
    }
}
