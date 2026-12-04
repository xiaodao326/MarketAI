package com.marketai.backend.ai.datasource.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.SyncLogger;
import com.marketai.backend.ai.datasource.custom.CsvFileParser;
import com.marketai.backend.ai.datasource.custom.ExcelFileParser;
import com.marketai.backend.ai.datasource.custom.JsonFileParser;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.entity.Project;
import com.marketai.backend.entity.TrendData;
import com.marketai.backend.mapper.DataSourceMapper;
import com.marketai.backend.mapper.TrendDataMapper;
import com.marketai.backend.security.TeamAccessService;
import com.marketai.backend.service.impl.CustomDataSourceServiceImpl;
import com.marketai.backend.vo.datasource.CustomParseResultVO;
import com.marketai.backend.vo.datasource.CustomUploadResultVO;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CreationHelper;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 自定义上传真实文件集成测试。
 * <p>
 * 使用真实 CSV 文本、POI 生成的 xlsx 与 JSON 文件走真实解析器和
 * {@link CustomDataSourceServiceImpl}，只 Mock 持久层，不访问数据库与网络。
 * <p>
 * 默认 {@code mvn test} 不会执行；手动运行：
 * {@code mvn test -Pintegration -Dtest=CustomUploadIntegrationTest}。
 */
@Tag("integration")
@DisplayName("自定义上传真实文件集成测试")
@ExtendWith(MockitoExtension.class)
class CustomUploadIntegrationTest {

    private static final long PROJECT_ID = 10L;
    private static final long OWNER_ID = 1L;
    private static final long SOURCE_ID = 99L;

    @Mock
    private TeamAccessService teamAccessService;

    @Mock
    private DataSourceMapper dataSourceMapper;

    @Mock
    private TrendDataMapper trendDataMapper;

    @Mock
    private SyncLogger syncLogger;

    private CustomDataSourceServiceImpl service;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        service = new CustomDataSourceServiceImpl(
                teamAccessService,
                dataSourceMapper,
                trendDataMapper,
                objectMapper,
                List.of(new CsvFileParser(), new ExcelFileParser(), new JsonFileParser()),
                syncLogger);
    }

    @Test
    @DisplayName("CSV 文件解析：列名、预览与总行数")
    void shouldParseRealCsvFile() {
        String csv = "keyword,value,date\n"
                + "AI客服,120,2026-12-01\n"
                + "AI写作,88.5,2026/12/02\n";

        CustomParseResultVO result = service.parse(csvFile(csv));

        assertThat(result.getFileType()).isEqualTo("csv");
        assertThat(result.getColumns()).containsExactly("keyword", "value", "date");
        assertThat(result.getTotalRows()).isEqualTo(2);
        assertThat(result.getPreview()).hasSize(2);
        assertThat(result.getPreview().get(0))
                .containsEntry("keyword", "AI客服")
                .containsEntry("value", "120")
                .containsEntry("date", "2026-12-01");
        assertThat(result.getPreview().get(1)).containsEntry("date", "2026/12/02");
    }

    @Test
    @DisplayName("CSV 导入：合法行以 custom_upload/custom_metric 入库")
    void shouldImportRealCsvRows() {
        stubProjectAndSource();
        when(trendDataMapper.insertIgnoreBatch(anyList()))
                .thenAnswer(invocation -> ((List<?>) invocation.getArgument(0)).size());

        String csv = "keyword,value,date\n"
                + "AI客服,120,2026-12-01\n"
                + "AI写作,88.5,2026/12/02\n";

        CustomUploadResultVO result = service.upload(
                PROJECT_ID, csvFile(csv), mapping("keyword", "value", "date"));

        assertThat(result.getTotalRows()).isEqualTo(2);
        assertThat(result.getImportedRows()).isEqualTo(2);
        assertThat(result.getInvalidRows()).isZero();
        assertThat(result.getSkippedRows()).isZero();

        List<TrendData> inserted = captureInsertedRows();
        assertThat(inserted).hasSize(2);
        TrendData first = inserted.get(0);
        assertThat(first.getProjectId()).isEqualTo(PROJECT_ID);
        assertThat(first.getKeyword()).isEqualTo("AI客服");
        assertThat(first.getSource()).isEqualTo("custom_upload");
        assertThat(first.getSourceId()).isEqualTo(SOURCE_ID);
        assertThat(first.getMetricType()).isEqualTo("custom_metric");
        assertThat(first.getValue()).isEqualByComparingTo(new BigDecimal("120.00"));
        assertThat(first.getDataDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(first.getConfidence()).isEqualByComparingTo(new BigDecimal("1.00"));
        assertThat(first.getRawData()).contains("AI客服");
        assertThat(inserted.get(1).getValue()).isEqualByComparingTo(new BigDecimal("88.50"));
        assertThat(inserted.get(1).getDataDate()).isEqualTo(LocalDate.of(2026, 12, 2));
    }

    @Test
    @DisplayName("POI 生成的 xlsx 解析与导入：日期单元格映射为 yyyy-MM-dd")
    void shouldParseAndImportPoiGeneratedExcel() throws IOException {
        byte[] xlsx = buildXlsx();
        MultipartFile file = new MockMultipartFile(
                "file", "data.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx);

        CustomParseResultVO parsed = service.parse(file);
        assertThat(parsed.getFileType()).isEqualTo("xlsx");
        assertThat(parsed.getColumns()).containsExactly("keyword", "value", "date");
        assertThat(parsed.getTotalRows()).isEqualTo(3);
        assertThat(parsed.getPreview()).hasSize(3);
        assertThat(parsed.getPreview().get(0)).containsEntry("date", "2026-12-03");
        assertThat(parsed.getPreview().get(1)).containsEntry("date", "2026-12-04");

        stubProjectAndSource();
        when(trendDataMapper.insertIgnoreBatch(anyList()))
                .thenAnswer(invocation -> ((List<?>) invocation.getArgument(0)).size());

        // 第三行 value 非数字，应记入 invalidRows 而不阻断前两行
        CustomUploadResultVO result = service.upload(
                PROJECT_ID, file, mapping("keyword", "value", "date"));

        assertThat(result.getTotalRows()).isEqualTo(3);
        assertThat(result.getImportedRows()).isEqualTo(2);
        assertThat(result.getInvalidRows()).isEqualTo(1);
        assertThat(result.getSkippedRows()).isZero();
        assertThat(result.getErrors()).hasSize(1);
        assertThat(result.getErrors().get(0).getRow()).isEqualTo(3);
        assertThat(result.getErrors().get(0).getMessage()).contains("value");

        List<TrendData> inserted = captureInsertedRows();
        assertThat(inserted).hasSize(2);
        assertThat(inserted).allSatisfy(row -> {
            assertThat(row.getSource()).isEqualTo("custom_upload");
            assertThat(row.getMetricType()).isEqualTo("custom_metric");
        });
        assertThat(inserted.get(0).getKeyword()).isEqualTo("AI客服");
        assertThat(inserted.get(0).getValue()).isEqualByComparingTo(new BigDecimal("120.00"));
        assertThat(inserted.get(1).getDataDate()).isEqualTo(LocalDate.of(2026, 12, 4));
    }

    @Test
    @DisplayName("JSON 导入：合法对象行入库，非法数值计入 invalidRows")
    void shouldImportRealJsonRows() {
        stubProjectAndSource();
        when(trendDataMapper.insertIgnoreBatch(anyList()))
                .thenAnswer(invocation -> ((List<?>) invocation.getArgument(0)).size());

        String json = "["
                + "{\"keyword\":\"AI客服\",\"value\":120,\"date\":\"2026-12-05\"},"
                + "{\"keyword\":\"AI写作\",\"value\":\"abc\",\"date\":\"2026-12-06\"}"
                + "]";

        CustomUploadResultVO result = service.upload(
                PROJECT_ID, jsonFile(json), mapping("keyword", "value", "date"));

        assertThat(result.getTotalRows()).isEqualTo(2);
        assertThat(result.getImportedRows()).isEqualTo(1);
        assertThat(result.getInvalidRows()).isEqualTo(1);
        assertThat(result.getSkippedRows()).isZero();

        List<TrendData> inserted = captureInsertedRows();
        assertThat(inserted).hasSize(1);
        TrendData row = inserted.get(0);
        assertThat(row.getKeyword()).isEqualTo("AI客服");
        assertThat(row.getSource()).isEqualTo("custom_upload");
        assertThat(row.getMetricType()).isEqualTo("custom_metric");
        assertThat(row.getValue()).isEqualByComparingTo(new BigDecimal("120.00"));
        assertThat(row.getDataDate()).isEqualTo(LocalDate.of(2026, 12, 5));
    }

    private void stubProjectAndSource() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenReturn(Project.builder().id(PROJECT_ID).userId(OWNER_ID).build());
        when(dataSourceMapper.selectOne(any()))
                .thenReturn(DataSourceInfo.builder()
                        .id(SOURCE_ID)
                        .code("custom_upload")
                        .enabled(false)
                        .build());
    }

    @SuppressWarnings("unchecked")
    private List<TrendData> captureInsertedRows() {
        ArgumentCaptor<List<TrendData>> captor = ArgumentCaptor.forClass(List.class);
        verify(trendDataMapper).insertIgnoreBatch(captor.capture());
        return captor.getValue();
    }

    /**
     * 用 POI 生成真实 xlsx：两行合法数据（日期为数值日期单元格）+ 一行非法数值。
     */
    private byte[] buildXlsx() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("data");
            CreationHelper helper = workbook.getCreationHelper();
            CellStyle dateStyle = workbook.createCellStyle();
            dateStyle.setDataFormat(helper.createDataFormat().getFormat("yyyy-mm-dd"));

            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("keyword");
            header.createCell(1).setCellValue("value");
            header.createCell(2).setCellValue("date");

            Row valid = sheet.createRow(1);
            valid.createCell(0).setCellValue("AI客服");
            valid.createCell(1).setCellValue(120);
            valid.createCell(2).setCellValue(LocalDate.of(2026, 12, 3));
            valid.getCell(2).setCellStyle(dateStyle);

            Row another = sheet.createRow(2);
            another.createCell(0).setCellValue("AI写作");
            another.createCell(1).setCellValue(88.5);
            another.createCell(2).setCellValue(LocalDate.of(2026, 12, 4));
            another.getCell(2).setCellStyle(dateStyle);

            Row invalid = sheet.createRow(3);
            invalid.createCell(0).setCellValue("AI绘画");
            invalid.createCell(1).setCellValue("not-a-number");
            invalid.createCell(2).setCellValue(LocalDate.of(2026, 12, 5));
            invalid.getCell(2).setCellStyle(dateStyle);

            workbook.write(out);
            return out.toByteArray();
        }
    }

    private MultipartFile csvFile(String content) {
        return new MockMultipartFile(
                "file", "data.csv", "text/csv", content.getBytes(StandardCharsets.UTF_8));
    }

    private MultipartFile jsonFile(String content) {
        return new MockMultipartFile(
                "file", "data.json", "application/json", content.getBytes(StandardCharsets.UTF_8));
    }

    private String mapping(String keyword, String value, String date) {
        try {
            return objectMapper.writeValueAsString(Map.of(
                    "keyword", keyword,
                    "value", value,
                    "date", date));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
