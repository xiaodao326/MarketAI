package com.marketai.backend.ai.datasource.custom;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CreationHelper;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 自定义上传文件解析器单元测试。
 * 覆盖 CSV（BOM、行数上限）、Excel（日期单元格）、JSON（数组/包装对象）与扩展名校验。
 */
@DisplayName("自定义上传文件解析器")
class CustomFileParserTest {

    @Test
    @DisplayName("CSV: 带 BOM 与表头时解析出列和一行数据")
    void shouldParseCsvWithBom() {
        // \uFEFF 模拟 Excel 导出的 UTF-8 BOM
        String csv = "\uFEFFkeyword,value,date\nAI客服,120,2026-12-01\n";

        ParsedFile parsed = new CsvFileParser().parse(
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), "demo.csv");

        assertThat(parsed.getFileType()).isEqualTo("csv");
        assertThat(parsed.getColumns()).containsExactly("keyword", "value", "date");
        assertThat(parsed.getRows()).hasSize(1);
        assertThat(parsed.getRows().get(0))
                .containsEntry("keyword", "AI客服")
                .containsEntry("value", "120")
                .containsEntry("date", "2026-12-01");
        assertThat(parsed.getTotalRows()).isEqualTo(1);
    }

    @Test
    @DisplayName("Excel: 解析表头与日期单元格为 yyyy-MM-dd")
    void shouldParseExcelWithDateCell() throws Exception {
        byte[] xlsx = buildXlsx();

        ParsedFile parsed = new ExcelFileParser().parse(new ByteArrayInputStream(xlsx), "demo.xlsx");

        assertThat(parsed.getFileType()).isEqualTo("xlsx");
        assertThat(parsed.getColumns()).containsExactly("keyword", "value", "date");
        assertThat(parsed.getRows()).hasSize(1);
        assertThat(parsed.getRows().get(0))
                .containsEntry("keyword", "AI客服")
                .containsEntry("value", "120")
                .containsEntry("date", "2026-12-01");
        assertThat(parsed.getTotalRows()).isEqualTo(1);
    }

    @Test
    @DisplayName("JSON: 顶层数组解析为列与行")
    void shouldParseJsonArray() {
        String json = "[{\"keyword\":\"AI客服\",\"value\":120,\"date\":\"2026-12-01\"}]";

        ParsedFile parsed = new JsonFileParser().parse(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), "demo.json");

        assertThat(parsed.getFileType()).isEqualTo("json");
        assertThat(parsed.getColumns()).containsExactly("keyword", "value", "date");
        assertThat(parsed.getRows()).hasSize(1);
        assertThat(parsed.getRows().get(0))
                .containsEntry("keyword", "AI客服")
                .containsEntry("value", "120")
                .containsEntry("date", "2026-12-01");
        assertThat(parsed.getTotalRows()).isEqualTo(1);
    }

    @Test
    @DisplayName("JSON: {\"data\":[...]} 包装对象同样解析")
    void shouldParseJsonWrappedInData() {
        String json = "{\"data\":[{\"keyword\":\"AI客服\",\"value\":120}]}";

        ParsedFile parsed = new JsonFileParser().parse(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), "demo.json");

        assertThat(parsed.getColumns()).containsExactly("keyword", "value");
        assertThat(parsed.getRows()).hasSize(1);
        Map<String, String> row = parsed.getRows().get(0);
        assertThat(row.get("keyword")).isEqualTo("AI客服");
        assertThat(row.get("value")).isEqualTo("120");
        assertThat(parsed.getTotalRows()).isEqualTo(1);
    }

    @Test
    @DisplayName("不支持的扩展名应抛出 IllegalArgumentException")
    void shouldRejectUnsupportedExtension() {
        byte[] content = "keyword,value,date".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> new CsvFileParser().parse(
                new ByteArrayInputStream(content), "demo.txt"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("CSV: 超过行数上限应抛出 IllegalArgumentException")
    void shouldRejectCsvExceedingRowLimit() {
        String csv = "keyword,value,date\n"
                + "A,1,2026-12-01\n"
                + "B,2,2026-12-02\n"
                + "C,3,2026-12-03\n";

        // 包级构造注入小上限, 验证 3 行数据超过上限 2
        assertThatThrownBy(() -> new CsvFileParser(2).parse(
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), "demo.csv"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("行数");
    }

    @Test
    @DisplayName("CSV: 列数超过上限应抛出 IllegalArgumentException")
    void shouldRejectCsvExceedingColumnLimit() {
        String csv = headerWithColumns(CsvFileParser.MAX_COLUMNS + 1) + "\n1\n";

        assertThatThrownBy(() -> new CsvFileParser().parse(
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), "demo.csv"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("列数");
    }

    @Test
    @DisplayName("Excel: 列数超过上限应抛出 IllegalArgumentException")
    void shouldRejectExcelExceedingColumnLimit() throws Exception {
        byte[] xlsx = buildXlsxWithColumnCount(ExcelFileParser.MAX_COLUMNS + 1);

        assertThatThrownBy(() -> new ExcelFileParser().parse(
                new ByteArrayInputStream(xlsx), "demo.xlsx"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("列数");
    }

    @Test
    @DisplayName("JSON: 首个对象键数超过上限应抛出 IllegalArgumentException")
    void shouldRejectJsonExceedingColumnLimit() {
        StringBuilder json = new StringBuilder("[{");
        for (int i = 0; i <= JsonFileParser.MAX_COLUMNS; i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append("\"c").append(i).append("\":1");
        }
        json.append("}]");

        assertThatThrownBy(() -> new JsonFileParser().parse(
                new ByteArrayInputStream(json.toString().getBytes(StandardCharsets.UTF_8)), "demo.json"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("列数");
    }

    private static String headerWithColumns(int count) {
        StringBuilder header = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                header.append(',');
            }
            header.append("c").append(i);
        }
        return header.toString();
    }

    private byte[] buildXlsxWithColumnCount(int count) throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("data");
            Row header = sheet.createRow(0);
            for (int i = 0; i < count; i++) {
                header.createCell(i).setCellValue("c" + i);
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }

    /** 用 POI 生成一个包含表头、数值与日期单元格的 xlsx */
    private byte[] buildXlsx() throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("data");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("keyword");
            header.createCell(1).setCellValue("value");
            header.createCell(2).setCellValue("date");

            Row data = sheet.createRow(1);
            data.createCell(0).setCellValue("AI客服");
            data.createCell(1).setCellValue(120);

            CreationHelper creationHelper = workbook.getCreationHelper();
            CellStyle dateStyle = workbook.createCellStyle();
            dateStyle.setDataFormat(creationHelper.createDataFormat().getFormat("yyyy-mm-dd"));
            var dateCell = data.createCell(2);
            dateCell.setCellValue(java.sql.Date.valueOf(LocalDate.of(2026, 12, 1)));
            dateCell.setCellStyle(dateStyle);

            workbook.write(out);
            return out.toByteArray();
        }
    }
}
