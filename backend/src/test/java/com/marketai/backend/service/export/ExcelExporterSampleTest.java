package com.marketai.backend.service.export;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.dto.export.ReportExportOptions;
import com.marketai.backend.dto.report.CoverConfig;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.dto.report.ReportSettings;
import com.marketai.backend.vo.export.ReportRenderVO;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Excel 导出示例测试：导出后用 XSSFWorkbook 读回，校验概览标题与各数据 sheet。
 */
@DisplayName("ExcelExporter 示例导出测试")
class ExcelExporterSampleTest {

    @Test
    @DisplayName("应生成包含概览、趋势、表格与画像 sheet 的 XLSX 文件")
    void shouldExportSampleXlsx() throws Exception {
        ExcelExporter exporter = new ExcelExporter(new ObjectMapper());
        ReportRenderVO report = buildSampleReport();
        ReportExportOptions options = ReportExportOptions.fromSettings(report.getSettings());
        options.setIncludeRawAppendix(true);

        Path target = Path.of("target", "export-samples", "sample.xlsx");
        Files.createDirectories(target.getParent());
        exporter.export(report, options, target, percent -> { });

        assertThat(target).exists();
        assertThat(Files.size(target)).isGreaterThan(1024);

        try (InputStream in = Files.newInputStream(target);
             XSSFWorkbook workbook = new XSSFWorkbook(in)) {

            assertThat(workbook.getSheet("报告概览")).isNotNull();
            Sheet overview = workbook.getSheet("报告概览");
            assertThat(overview.getRow(0).getCell(0).getStringCellValue())
                    .contains("新能源汽车市场分析报告");

            assertThat(workbook.getSheet("趋势数据")).isNotNull();
            assertThat(workbook.getSheet("表格数据")).isNotNull();
            assertThat(workbook.getSheet("用户画像")).isNotNull();
            assertThat(workbook.getSheet("原始数据")).isNotNull();

            assertThat(workbook.getSheet("趋势数据").getLastRowNum()).isGreaterThan(0);
            assertThat(workbook.getSheet("表格数据").getLastRowNum()).isGreaterThan(0);
            assertThat(workbook.getSheet("用户画像").getLastRowNum()).isGreaterThan(0);
            // showDataSources=true 时图表/表格数据下方应出现来源脚注
            assertThat(sheetContains(workbook.getSheet("趋势数据"), "数据来源：MarketAI 聚合数据")).isTrue();
            assertThat(sheetContains(workbook.getSheet("表格数据"), "数据来源：MarketAI 聚合数据")).isTrue();
        }
    }

    @Test
    @DisplayName("原始数据附录应截断超过 Excel 单元格上限的内容")
    void shouldTruncateOversizedRawCell() throws Exception {
        ExcelExporter exporter = new ExcelExporter(new ObjectMapper());
        String longText = "长".repeat(40000);
        ReportRenderVO report = ReportRenderVO.builder()
                .id(1L)
                .projectId(1L)
                .title("超长内容报告")
                .blocks(List.of(block("rich_text", 0, Map.of("html", longText), Map.of())))
                .build();
        ReportExportOptions options = ReportExportOptions.fromSettings(report.getSettings());
        options.setIncludeRawAppendix(true);

        Path target = Path.of("target", "export-samples", "raw-truncate.xlsx");
        Files.createDirectories(target.getParent());
        exporter.export(report, options, target, percent -> { });

        try (InputStream in = Files.newInputStream(target);
             XSSFWorkbook workbook = new XSSFWorkbook(in)) {
            Sheet raw = workbook.getSheet("原始数据");
            assertThat(raw).isNotNull();
            Cell configCell = raw.getRow(1).getCell(2);
            assertThat(configCell.getStringCellValue().length()).isLessThanOrEqualTo(32767);
            assertThat(configCell.getStringCellValue()).endsWith("…");
        }
    }

    private boolean sheetContains(Sheet sheet, String text) {
        for (int rowIndex = sheet.getFirstRowNum(); rowIndex <= sheet.getLastRowNum(); rowIndex++) {
            Row row = sheet.getRow(rowIndex);
            if (row == null) {
                continue;
            }
            for (Cell cell : row) {
                if (cell.toString().contains(text)) {
                    return true;
                }
            }
        }
        return false;
    }

    private ReportRenderVO buildSampleReport() {
        CoverConfig coverConfig = new CoverConfig();
        coverConfig.setSubtitle("2026 年第四季度市场洞察");
        coverConfig.setBrandColor("#6366F1");

        ReportSettings settings = new ReportSettings();
        settings.setShowCharts(true);
        settings.setShowDataSources(true);
        settings.setShowLogo(true);

        return ReportRenderVO.builder()
                .id(1L)
                .projectId(1L)
                .title("新能源汽车市场分析报告")
                .description("基于公开数据聚合的市场需求与竞争格局分析。")
                .coverConfig(coverConfig)
                .settings(settings)
                .blocks(List.of(
                        block("cover", 0, Map.of(), Map.of()),
                        block("trend_chart", 1,
                                Map.of("title", "搜索热度趋势"),
                                trendData()),
                        block("table", 2,
                                Map.of("columns", List.of("指标", "数值", "变化")),
                                tableData()),
                        block("persona", 3, Map.of("title", "核心用户"), personaData())
                ))
                .version(3)
                .build();
    }

    private ReportBlock block(String type, int order, Map<String, Object> config, Map<String, Object> data) {
        return ReportBlock.builder()
                .id("block-" + order)
                .type(type)
                .order(order)
                .config(new LinkedHashMap<>(config))
                .data(new LinkedHashMap<>(data))
                .build();
    }

    private Map<String, Object> trendData() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("categories", List.of("1月", "2月", "3月"));
        data.put("series", List.of(
                Map.of("name", "搜索热度", "data", List.of(32, 45, 38)),
                Map.of("name", "社媒讨论", "data", List.of(20, 28, 35))
        ));
        return data;
    }

    private Map<String, Object> tableData() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("rows", List.of(
                Map.of("指标", "续航里程", "数值", "1280", "变化", "+12.5%"),
                Map.of("指标", "充电网络", "数值", "960", "变化", "+8.3%")
        ));
        return data;
    }

    private Map<String, Object> personaData() {
        Map<String, Object> persona = new LinkedHashMap<>();
        persona.put("name", "张先生");
        persona.put("role", "产品经理");
        persona.put("ageRange", "28-35岁");
        persona.put("tags", List.of("注重续航", "关注智能座舱"));
        persona.put("quote", "希望充电像加油一样方便。");
        persona.put("goals", List.of("降低用车成本", "提升通勤体验"));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("personas", List.of(persona));
        return data;
    }
}
