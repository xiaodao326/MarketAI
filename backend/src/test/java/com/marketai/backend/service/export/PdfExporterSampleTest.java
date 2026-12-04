package com.marketai.backend.service.export;

import com.marketai.backend.config.ReportExportProperties;
import com.marketai.backend.config.ReportTemplateConfig;
import com.marketai.backend.dto.export.ReportExportOptions;
import com.marketai.backend.dto.report.CoverConfig;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.dto.report.ReportSettings;
import com.marketai.backend.util.ChartImageGenerator;
import com.marketai.backend.vo.export.ReportRenderVO;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.thymeleaf.TemplateEngine;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * PDF 导出示例测试：用真实字体生成一份包含封面、趋势图、表格与富文本的样例 PDF。
 */
@DisplayName("PdfExporter 示例导出测试")
class PdfExporterSampleTest {

    @Test
    @DisplayName("应生成包含中文与图表的 PDF 文件")
    void shouldExportSamplePdf() throws Exception {
        Assumptions.assumeTrue(
                new ClassPathResource("fonts/NotoSansSC-Regular.ttf").exists(),
                "字体缺失: fonts/NotoSansSC-Regular.ttf");

        ReportExportProperties properties = new ReportExportProperties();
        ReportFontProvider fontProvider = new ReportFontProvider(properties);
        TemplateEngine templateEngine = new ReportTemplateConfig().reportTemplateEngine();
        ChartImageGenerator chartImageGenerator = new ChartImageGenerator(fontProvider);
        PdfExporter exporter = new PdfExporter(templateEngine, chartImageGenerator, fontProvider);

        ReportRenderVO report = buildSampleReport();
        ReportExportOptions options = ReportExportOptions.fromSettings(report.getSettings());

        Path target = Path.of("target", "export-samples", "sample.pdf");
        Files.createDirectories(target.getParent());
        exporter.export(report, options, target, percent -> { });

        assertThat(target).exists();
        byte[] pdf = Files.readAllBytes(target);
        assertThat(pdf.length).isGreaterThan(1024);
        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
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
                        block("rich_text", 3,
                                Map.of("html", "<h2>核心结论</h2><p>新能源汽车市场保持增长，用户对续航与补能的关注持续上升。</p>"),
                                Map.of())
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
        data.put("categories", List.of("1月", "2月", "3月", "4月", "5月", "6月"));
        data.put("series", List.of(
                Map.of("name", "搜索热度", "data", List.of(32, 45, 38, 60, 72, 68)),
                Map.of("name", "社媒讨论", "data", List.of(20, 28, 35, 42, 50, 58))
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
}
