package com.marketai.backend.service.export;

import com.marketai.backend.config.ReportExportProperties;
import com.marketai.backend.dto.export.ReportExportOptions;
import com.marketai.backend.dto.report.CoverConfig;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.dto.report.ReportSettings;
import com.marketai.backend.util.ChartImageGenerator;
import com.marketai.backend.vo.export.ReportRenderVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * PPT 导出示例测试：用原生 XSLFChart 生成一份包含封面、趋势图与表格的样例 PPT。
 */
@DisplayName("PptExporter 示例导出测试")
class PptExporterSampleTest {

    @Test
    @DisplayName("应生成包含原生图表与表格的 PPTX 文件")
    void shouldExportSamplePptx() throws Exception {
        ReportFontProvider fontProvider = new ReportFontProvider(new ReportExportProperties());
        ChartImageGenerator chartImageGenerator = new ChartImageGenerator(fontProvider);
        PptExporter exporter = new PptExporter(chartImageGenerator, fontProvider);

        ReportRenderVO report = buildSampleReport();
        ReportExportOptions options = ReportExportOptions.fromSettings(report.getSettings());

        Path target = Path.of("target", "export-samples", "sample.pptx");
        Files.createDirectories(target.getParent());
        exporter.export(report, options, target, percent -> { });

        assertThat(target).exists();
        assertThat(Files.size(target)).isGreaterThan(1024);

        try (ZipFile zip = new ZipFile(target.toFile())) {
            assertThat(zip.getEntry("ppt/slides/slide1.xml")).isNotNull();
            assertThat(zip.getEntry("ppt/charts/chart1.xml")).isNotNull();
            // showDataSources=true 时图表页底部应有来源脚注
            ZipEntry chartSlide = zip.getEntry("ppt/slides/slide2.xml");
            assertThat(chartSlide).isNotNull();
            String chartSlideXml = new String(zip.getInputStream(chartSlide).readAllBytes(),
                    StandardCharsets.UTF_8);
            assertThat(chartSlideXml).contains("数据来源：MarketAI 聚合数据");
        }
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
                                Map.of("html", "<h2>核心结论</h2><p>新能源汽车市场保持增长。</p>"),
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
