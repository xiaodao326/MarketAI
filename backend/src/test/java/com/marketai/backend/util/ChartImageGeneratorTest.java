package com.marketai.backend.util;

import com.marketai.backend.config.ReportExportProperties;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.service.export.ReportFontProvider;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 图表生成测试：使用真实 JFreeChart 渲染四类图表，防止运行镜像缺少 AWT/fontconfig 时静默产出空图。
 */
@DisplayName("ChartImageGenerator 图表渲染测试")
class ChartImageGeneratorTest {

    @BeforeAll
    static void enableHeadless() {
        // 测试环境没有显示设备，显式启用 headless 模式
        System.setProperty("java.awt.headless", "true");
    }

    @Test
    @DisplayName("折线/柱状/饼图/雷达图应生成合法 PNG")
    void shouldRenderChartsAsPng() {
        Assumptions.assumeTrue(
                new ClassPathResource("fonts/NotoSansSC-Regular.ttf").exists(),
                "字体缺失: fonts/NotoSansSC-Regular.ttf");
        ChartImageGenerator generator = new ChartImageGenerator(
                new ReportFontProvider(new ReportExportProperties()));

        assertPng("trend_chart", generator.render(block("trend_chart", categoryData()), "#6366F1"));
        assertPng("bar_chart", generator.render(block("bar_chart", categoryData()), "#6366F1"));
        assertPng("pie_chart", generator.render(block("pie_chart", pieData()), "#6366F1"));
        assertPng("radar", generator.render(block("radar", radarData()), "#6366F1"));
    }

    private void assertPng(String type, byte[] png) {
        assertThat(png).as("%s 图表应生成 PNG", type).isNotNull();
        assertThat(png.length).as("%s PNG 长度", type).isGreaterThan(8);
        // PNG 文件签名: 89 50 4E 47
        assertThat(new int[]{png[0] & 0xFF, png[1] & 0xFF, png[2] & 0xFF, png[3] & 0xFF})
                .as("%s PNG 签名", type)
                .containsExactly(0x89, 0x50, 0x4E, 0x47);
    }

    private ReportBlock block(String type, Map<String, Object> data) {
        return ReportBlock.builder()
                .id("block-" + type)
                .type(type)
                .order(0)
                .config(new LinkedHashMap<>())
                .data(new LinkedHashMap<>(data))
                .build();
    }

    private Map<String, Object> categoryData() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("categories", List.of("1月", "2月", "3月", "4月"));
        data.put("series", List.of(
                Map.of("name", "搜索热度", "data", List.of(32, 45, 38, 60)),
                Map.of("name", "社媒讨论", "data", List.of(20, 28, 35, 42))
        ));
        return data;
    }

    private Map<String, Object> pieData() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("series", List.of(
                Map.of("name", "线上", "value", 45),
                Map.of("name", "线下", "value", 30),
                Map.of("name", "其他", "value", 25)
        ));
        return data;
    }

    private Map<String, Object> radarData() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("indicators", List.of(
                Map.of("name", "需求强度", "max", 100),
                Map.of("name", "竞争饱和度", "max", 100),
                Map.of("name", "增长潜力", "max", 100),
                Map.of("name", "进入壁垒", "max", 100)
        ));
        data.put("series", List.of(
                Map.of("name", "本项目", "values", List.of(82, 65, 78, 45)),
                Map.of("name", "行业平均", "values", List.of(70, 72, 60, 58))
        ));
        return data;
    }
}
