package com.marketai.backend.service.export;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.dto.export.ReportExportOptions;
import com.marketai.backend.dto.report.CoverConfig;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.dto.report.ReportSettings;
import com.marketai.backend.vo.export.ReportRenderVO;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Excel 导出器：Apache POI XSSF。
 *
 * <p>固定输出“报告概览”sheet，再按报告内容追加“趋势数据”“表格数据”“用户画像”；
 * 打开原始附录时追加“原始数据”sheet。表头统一使用报告品牌色。</p>
 */
@Slf4j
@Component
public class ExcelExporter implements ReportExporter {

    private static final String DEFAULT_BRAND_COLOR = "#315F92";
    private static final String NO_DATA = "暂无数据";
    private static final String DATA_SOURCE_NOTE = "数据来源：MarketAI 聚合数据";
    private static final List<String> DEFAULT_TABLE_COLUMNS = List.of("指标", "数值", "变化");

    /** Excel 单个单元格的字符上限，超出会抛 IllegalArgumentException */
    private static final int MAX_CELL_CHARS = 32767;

    private static final Set<String> CHART_TYPES =
            Set.of("trend_chart", "bar_chart", "pie_chart", "radar");

    private static final Pattern BRAND_COLOR_PATTERN = Pattern.compile("^#[0-9A-Fa-f]{6}$");

    private static final int MIN_COLUMN_WIDTH = 10;
    private static final int MAX_COLUMN_WIDTH = 60;

    private static final DateTimeFormatter TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ObjectMapper objectMapper;

    public ExcelExporter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String format() {
        return "excel";
    }

    @Override
    public String extension() {
        return "xlsx";
    }

    @Override
    public void export(ReportRenderVO report, ReportExportOptions options,
                       Path target, ProgressCallback progress) throws Exception {
        Color brand = parseBrandColor(report != null ? report.getCoverConfig() : null);
        boolean showDataSources = resolveShowDataSources(report, options);
        progress.update(30);

        Path parent = target.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Styles styles = new Styles(workbook, brand);
            List<ReportBlock> blocks = normalizeBlocks(report);

            writeOverview(workbook, styles, report, blocks);
            if (blocks.stream().anyMatch(block -> CHART_TYPES.contains(block.getType()))) {
                writeTrendSheet(workbook, styles, blocks, showDataSources);
            }
            if (blocks.stream().anyMatch(block -> "table".equals(block.getType()))) {
                writeTableSheet(workbook, styles, blocks, showDataSources);
            }
            if (blocks.stream().anyMatch(block -> "persona".equals(block.getType()))) {
                writePersonaSheet(workbook, styles, blocks);
            }
            if (options != null && Boolean.TRUE.equals(options.getIncludeRawAppendix())) {
                writeRawAppendix(workbook, styles, blocks);
            }
            progress.update(60);

            try (OutputStream out = Files.newOutputStream(target)) {
                workbook.write(out);
            }
            progress.update(90);
        } catch (Exception e) {
            // 导出失败时清理半成品文件，清理失败不覆盖原始异常
            try {
                Files.deleteIfExists(target);
            } catch (Exception cleanupError) {
                log.warn("[ExcelExporter] 清理失败的导出文件时出错: {}", target, cleanupError);
            }
            throw e;
        }
        progress.update(100);
    }

    /**
     * 概览 sheet：标题、描述、生成时间、版本、分享链接（若有）与内容块数量。
     */
    private void writeOverview(XSSFWorkbook workbook, Styles styles,
                               ReportRenderVO report, List<ReportBlock> blocks) {
        Sheet sheet = workbook.createSheet("报告概览");
        int rowIndex = 0;

        Row titleRow = sheet.createRow(rowIndex++);
        Cell titleCell = titleRow.createCell(0);
        titleCell.setCellValue(report != null && report.getTitle() != null ? report.getTitle() : "市场分析报告");
        titleCell.setCellStyle(styles.title);

        Row descriptionRow = sheet.createRow(rowIndex++);
        Cell descriptionCell = descriptionRow.createCell(0);
        descriptionCell.setCellValue(report != null && report.getDescription() != null ? report.getDescription() : "");
        descriptionCell.setCellStyle(styles.wrap);

        rowIndex++; // 空行

        rowIndex = writeOverviewRow(sheet, rowIndex, "生成时间", generatedAt(report), styles);
        rowIndex = writeOverviewRow(sheet, rowIndex, "版本",
                report != null && report.getVersion() != null ? "v" + report.getVersion() : "-", styles);
        writeOverviewRow(sheet, rowIndex, "内容块数量", String.valueOf(blocks.size()), styles);

        // 分享链接仅在渲染 VO 携带分享 token 时输出
        String shareLink = shareLink(report);
        if (shareLink != null && !shareLink.isBlank()) {
            writeOverviewRow(sheet, rowIndex + 1, "分享链接", shareLink, styles);
        }
        autoSizeColumns(sheet);
    }

    private int writeOverviewRow(Sheet sheet, int rowIndex, String label, String value, Styles styles) {
        Row row = sheet.createRow(rowIndex);
        Cell labelCell = row.createCell(0);
        labelCell.setCellValue(label);
        labelCell.setCellStyle(styles.label);
        Cell valueCell = row.createCell(1);
        valueCell.setCellValue(value);
        valueCell.setCellStyle(styles.body);
        return rowIndex + 1;
    }

    /**
     * 趋势数据 sheet：trend/bar 展开分类 + 多系列，pie 展开名称/数值，radar 展开指标/系列值。
     */
    private void writeTrendSheet(XSSFWorkbook workbook, Styles styles, List<ReportBlock> blocks,
                                 boolean showDataSources) {
        Sheet sheet = workbook.createSheet("趋势数据");
        int rowIndex = 0;
        for (ReportBlock block : blocks) {
            if (!CHART_TYPES.contains(block.getType())) {
                continue;
            }
            rowIndex = writeSectionTitle(sheet, rowIndex, blockTitle(block, "数据图表"), styles);
            rowIndex = switch (block.getType()) {
                case "pie_chart" -> writePie(sheet, rowIndex, block, styles);
                case "radar" -> writeCategorySeries(sheet, rowIndex, block, "指标", styles);
                default -> writeCategorySeries(sheet, rowIndex, block, "分类", styles);
            };
            if (showDataSources) {
                rowIndex = writeSourceNote(sheet, rowIndex, styles);
            }
            rowIndex++; // 块之间留一行
        }
        autoSizeColumns(sheet);
    }

    private int writePie(Sheet sheet, int rowIndex, ReportBlock block, Styles styles) {
        List<Map<String, Object>> series = readMapList(block.getData().get("series"));
        rowIndex = writeHeader(sheet, rowIndex, List.of("名称", "数值"), styles);
        if (series.isEmpty()) {
            return writeNoData(sheet, rowIndex, 2, styles);
        }
        for (Map<String, Object> item : series) {
            Row row = sheet.createRow(rowIndex++);
            writeString(row, 0, value(item.get("name")), styles.body);
            writeNumber(row, 1, item.get("value"), styles.body);
        }
        return rowIndex;
    }

    private int writeCategorySeries(Sheet sheet, int rowIndex, ReportBlock block,
                                    String categoryHeader, Styles styles) {
        boolean radarChart = "radar".equals(block.getType());
        List<String> categories = radarChart
                ? readIndicatorNames(block.getData().get("indicators"))
                : readStringList(block.getData().get("categories"));
        List<Map<String, Object>> series = readMapList(block.getData().get("series"));

        List<String> headers = new ArrayList<>();
        headers.add(categoryHeader);
        for (int i = 0; i < series.size(); i++) {
            headers.add(seriesName(series.get(i), i));
        }
        if (headers.size() == 1) {
            headers.add("数值");
        }
        rowIndex = writeHeader(sheet, rowIndex, headers, styles);

        if (categories.isEmpty() || series.isEmpty()) {
            return writeNoData(sheet, rowIndex, headers.size(), styles);
        }
        for (int i = 0; i < categories.size(); i++) {
            Row row = sheet.createRow(rowIndex++);
            writeString(row, 0, categories.get(i), styles.body);
            for (int s = 0; s < series.size(); s++) {
                Object rawValues = radarChart
                        ? series.get(s).get("values")
                        : series.get(s).get("data");
                writeNumber(row, s + 1, valueAt(rawValues, i), styles.body);
            }
        }
        return rowIndex;
    }

    /**
     * 表格数据 sheet：按每个表格块的 config.columns 展开 rows。
     */
    private void writeTableSheet(XSSFWorkbook workbook, Styles styles, List<ReportBlock> blocks,
                                 boolean showDataSources) {
        Sheet sheet = workbook.createSheet("表格数据");
        int rowIndex = 0;
        for (ReportBlock block : blocks) {
            if (!"table".equals(block.getType())) {
                continue;
            }
            List<String> columns = readStringList(block.getConfig().get("columns"));
            if (columns.isEmpty()) {
                columns = DEFAULT_TABLE_COLUMNS;
            }
            rowIndex = writeSectionTitle(sheet, rowIndex, blockTitle(block, "数据表格"), styles);
            rowIndex = writeHeader(sheet, rowIndex, columns, styles);

            List<Map<String, Object>> rows = readMapList(block.getData().get("rows"));
            if (rows.isEmpty()) {
                rowIndex = writeNoData(sheet, rowIndex, columns.size(), styles);
            } else {
                for (Map<String, Object> source : rows) {
                    Row row = sheet.createRow(rowIndex++);
                    for (int col = 0; col < columns.size(); col++) {
                        writeValue(row, col, source.get(columns.get(col)), styles.body);
                    }
                }
            }
            if (showDataSources) {
                rowIndex = writeSourceNote(sheet, rowIndex, styles);
            }
            rowIndex++;
        }
        autoSizeColumns(sheet);
    }

    /** 在图表/表格数据后追加数据来源脚注行。 */
    private int writeSourceNote(Sheet sheet, int rowIndex, Styles styles) {
        Row row = sheet.createRow(rowIndex);
        Cell cell = row.createCell(0);
        cell.setCellValue(DATA_SOURCE_NOTE);
        cell.setCellStyle(styles.source);
        return rowIndex + 1;
    }

    /**
     * 用户画像 sheet：姓名/角色/年龄区间/标签/一句话/目标。
     */
    private void writePersonaSheet(XSSFWorkbook workbook, Styles styles, List<ReportBlock> blocks) {
        Sheet sheet = workbook.createSheet("用户画像");
        List<String> headers = List.of("姓名", "角色", "年龄区间", "标签", "一句话简介", "目标");
        int rowIndex = writeHeader(sheet, 0, headers, styles);

        boolean hasPersona = false;
        for (ReportBlock block : blocks) {
            if (!"persona".equals(block.getType())) {
                continue;
            }
            for (Map<String, Object> persona : readMapList(block.getData().get("personas"))) {
                hasPersona = true;
                Row row = sheet.createRow(rowIndex++);
                writeString(row, 0, value(persona.get("name")), styles.body);
                writeString(row, 1, value(persona.get("role")), styles.body);
                writeString(row, 2, value(persona.get("ageRange")), styles.body);
                writeString(row, 3, String.join("、", readStringList(persona.get("tags"))), styles.body);
                writeString(row, 4, value(persona.get("quote")), styles.body);
                writeString(row, 5, String.join("、", readStringList(persona.get("goals"))), styles.body);
            }
        }
        if (!hasPersona) {
            writeNoData(sheet, rowIndex, headers.size(), styles);
        }
        autoSizeColumns(sheet);
    }

    /**
     * 原始数据附录：每个 block 的 config/data JSON 各占一行。
     */
    private void writeRawAppendix(XSSFWorkbook workbook, Styles styles, List<ReportBlock> blocks) {
        Sheet sheet = workbook.createSheet("原始数据");
        int rowIndex = writeHeader(sheet, 0, List.of("序号", "类型", "配置(JSON)", "数据(JSON)"), styles);
        for (int i = 0; i < blocks.size(); i++) {
            ReportBlock block = blocks.get(i);
            Row row = sheet.createRow(rowIndex++);
            writeNumber(row, 0, i + 1, styles.body);
            writeString(row, 1, block.getType(), styles.body);
            writeString(row, 2, truncateCell(toJson(block.getConfig())), styles.wrap);
            writeString(row, 3, truncateCell(toJson(block.getData())), styles.wrap);
        }
        autoSizeColumns(sheet);
    }

    private int writeSectionTitle(Sheet sheet, int rowIndex, String title, Styles styles) {
        Row row = sheet.createRow(rowIndex);
        Cell cell = row.createCell(0);
        cell.setCellValue(title);
        cell.setCellStyle(styles.section);
        return rowIndex + 1;
    }

    private int writeHeader(Sheet sheet, int rowIndex, List<String> headers, Styles styles) {
        Row row = sheet.createRow(rowIndex);
        for (int i = 0; i < headers.size(); i++) {
            Cell cell = row.createCell(i);
            cell.setCellValue(headers.get(i));
            cell.setCellStyle(styles.header);
        }
        return rowIndex + 1;
    }

    private int writeNoData(Sheet sheet, int rowIndex, int columnCount, Styles styles) {
        Row row = sheet.createRow(rowIndex);
        Cell cell = row.createCell(0);
        cell.setCellValue(NO_DATA);
        cell.setCellStyle(styles.body);
        if (columnCount > 1) {
            sheet.addMergedRegion(new org.apache.poi.ss.util.CellRangeAddress(
                    rowIndex, rowIndex, 0, columnCount - 1));
        }
        return rowIndex + 1;
    }

    private void writeString(Row row, int column, String value, CellStyle style) {
        Cell cell = row.createCell(column);
        cell.setCellValue(value != null ? value : "");
        cell.setCellStyle(style);
    }

    private void writeNumber(Row row, int column, Object raw, CellStyle style) {
        if (raw instanceof Number number) {
            Cell cell = row.createCell(column);
            cell.setCellValue(number.doubleValue());
            cell.setCellStyle(style);
        } else {
            writeString(row, column, value(raw), style);
        }
    }

    private void writeValue(Row row, int column, Object raw, CellStyle style) {
        writeNumber(row, column, raw, style);
    }

    private void autoSizeColumns(Sheet sheet) {
        if (sheet.getPhysicalNumberOfRows() == 0) {
            return;
        }
        int columns = 1;
        for (int rowIndex = sheet.getFirstRowNum(); rowIndex <= sheet.getLastRowNum(); rowIndex++) {
            Row row = sheet.getRow(rowIndex);
            if (row != null) {
                columns = Math.max(columns, row.getLastCellNum());
            }
        }
        for (int col = 0; col < columns; col++) {
            int width = MIN_COLUMN_WIDTH;
            for (int rowIndex = sheet.getFirstRowNum(); rowIndex <= sheet.getLastRowNum(); rowIndex++) {
                Row row = sheet.getRow(rowIndex);
                if (row == null) {
                    continue;
                }
                Cell cell = row.getCell(col);
                if (cell != null) {
                    width = Math.max(width, displayWidth(cell.toString()));
                }
            }
            sheet.setColumnWidth(col, Math.min(MAX_COLUMN_WIDTH, width + 2) * 256);
        }
    }

    /** 中文字符按两个西文字符宽度估算 */
    private int displayWidth(String text) {
        int width = 0;
        for (int i = 0; i < text.length(); i++) {
            width += text.charAt(i) > 255 ? 2 : 1;
        }
        return width;
    }

    private List<ReportBlock> normalizeBlocks(ReportRenderVO report) {
        List<ReportBlock> blocks = new ArrayList<>();
        if (report == null || report.getBlocks() == null) {
            return blocks;
        }
        for (ReportBlock block : report.getBlocks()) {
            if (block == null || block.getType() == null) {
                continue;
            }
            if (block.getConfig() == null) {
                block.setConfig(new LinkedHashMap<>());
            }
            if (block.getData() == null) {
                block.setData(new LinkedHashMap<>());
            }
            blocks.add(block);
        }
        return blocks;
    }

    private String generatedAt(ReportRenderVO report) {
        LocalDateTime timestamp = null;
        if (report != null) {
            timestamp = report.getUpdatedAt() != null ? report.getUpdatedAt() : report.getCreatedAt();
        }
        return (timestamp != null ? timestamp : LocalDateTime.now()).format(TIMESTAMP_FORMAT);
    }

    /**
     * 分享链接：由 {@code ReportExportService} 在渲染后根据快照 token 填充。
     */
    private String shareLink(ReportRenderVO report) {
        return report == null ? null : report.getShareUrl();
    }

    /**
     * 截断超长单元格：Excel 单格上限 32767 字符，超出会抛 IllegalArgumentException。
     */
    private String truncateCell(String value) {
        if (value == null) {
            return "";
        }
        if (value.length() <= MAX_CELL_CHARS) {
            return value;
        }
        log.warn("[ExcelExporter] 单元格内容超过 Excel 上限，已截断: length={}", value.length());
        return value.substring(0, MAX_CELL_CHARS - 1) + "…";
    }

    /**
     * 解析是否展示数据来源：显式导出选项优先，其次报告设置，缺省视为 true。
     */
    private boolean resolveShowDataSources(ReportRenderVO report, ReportExportOptions options) {
        if (options != null && options.getShowDataSources() != null) {
            return options.getShowDataSources();
        }
        ReportSettings settings = report != null ? report.getSettings() : null;
        Boolean value = settings != null ? settings.getShowDataSources() : null;
        return value == null || value;
    }

    private String toJson(Object value) {
        if (value == null) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("[ExcelExporter] JSON 序列化失败: {}", e.getMessage());
            return String.valueOf(value);
        }
    }

    private String blockTitle(ReportBlock block, String fallback) {
        String configured = value(block.getConfig().get("title"));
        return configured.isBlank() ? fallback : configured;
    }

    private String seriesName(Map<String, Object> series, int index) {
        String name = value(series.get("name"));
        return name.isBlank() ? "系列 " + (index + 1) : name;
    }

    private List<String> readIndicatorNames(Object raw) {
        List<String> names = new ArrayList<>();
        for (Map<String, Object> indicator : readMapList(raw)) {
            names.add(value(indicator.get("name")));
        }
        return names;
    }

    private Object valueAt(Object raw, int index) {
        if (raw instanceof List<?> list && index >= 0 && index < list.size()) {
            return list.get(index);
        }
        return null;
    }

    private List<Map<String, Object>> readMapList(Object raw) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> normalized = new LinkedHashMap<>();
                    map.forEach((key, val) -> normalized.put(String.valueOf(key), val));
                    result.add(normalized);
                }
            }
        }
        return result;
    }

    private List<String> readStringList(Object raw) {
        List<String> result = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) {
                    result.add(String.valueOf(item));
                }
            }
        }
        return result;
    }

    private String value(Object raw) {
        return raw != null ? String.valueOf(raw) : "";
    }

    private Color parseBrandColor(CoverConfig cover) {
        String configured = cover != null ? cover.getBrandColor() : null;
        if (configured != null && BRAND_COLOR_PATTERN.matcher(configured).matches()) {
            return new Color(Integer.parseInt(configured.substring(1), 16));
        }
        return new Color(Integer.parseInt(DEFAULT_BRAND_COLOR.substring(1), 16));
    }

    /**
     * 预创建的单元格样式，避免逐单元格重复创建。
     */
    private static final class Styles {
        private final XSSFCellStyle title;
        private final XSSFCellStyle section;
        private final XSSFCellStyle label;
        private final XSSFCellStyle header;
        private final XSSFCellStyle body;
        private final XSSFCellStyle wrap;
        private final XSSFCellStyle source;

        private Styles(XSSFWorkbook workbook, Color brand) {
            title = workbook.createCellStyle();
            title.setFont(font(workbook, 16, true, IndexedColors.DARK_BLUE.getIndex()));

            section = workbook.createCellStyle();
            section.setFont(font(workbook, 13, true, IndexedColors.DARK_BLUE.getIndex()));

            label = workbook.createCellStyle();
            label.setFont(font(workbook, 11, true, IndexedColors.BLACK.getIndex()));

            header = workbook.createCellStyle();
            header.setFont(font(workbook, 11, true, IndexedColors.WHITE.getIndex()));
            header.setFillForegroundColor(color(brand));
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            border(header);

            body = workbook.createCellStyle();
            body.setFont(font(workbook, 11, false, IndexedColors.BLACK.getIndex()));
            body.setWrapText(true);
            border(body);

            wrap = workbook.createCellStyle();
            wrap.setFont(font(workbook, 11, false, IndexedColors.BLACK.getIndex()));
            wrap.setWrapText(true);

            source = workbook.createCellStyle();
            source.setFont(font(workbook, 9, false, IndexedColors.GREY_50_PERCENT.getIndex()));
        }

        private static Font font(XSSFWorkbook workbook, int size, boolean bold, short colorIndex) {
            Font font = workbook.createFont();
            font.setFontHeightInPoints((short) size);
            font.setBold(bold);
            font.setColor(colorIndex);
            return font;
        }

        private static void border(CellStyle style) {
            style.setBorderTop(BorderStyle.THIN);
            style.setBorderBottom(BorderStyle.THIN);
            style.setBorderLeft(BorderStyle.THIN);
            style.setBorderRight(BorderStyle.THIN);
        }

        private static XSSFColor color(Color color) {
            return new XSSFColor(new byte[]{
                    (byte) color.getRed(), (byte) color.getGreen(), (byte) color.getBlue()}, null);
        }
    }
}
