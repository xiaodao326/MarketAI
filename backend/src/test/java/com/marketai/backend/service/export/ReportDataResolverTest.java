package com.marketai.backend.service.export;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.dto.export.ReportSnapshot;
import com.marketai.backend.dto.report.CoverConfig;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.dto.report.ReportSettings;
import com.marketai.backend.entity.InsightReport;
import com.marketai.backend.entity.Persona;
import com.marketai.backend.mapper.InsightReportMapper;
import com.marketai.backend.mapper.PersonaMapper;
import com.marketai.backend.service.DashboardService;
import com.marketai.backend.vo.dashboard.KeywordRankVO;
import com.marketai.backend.vo.dashboard.MetricCardVO;
import com.marketai.backend.vo.dashboard.MetricsVO;
import com.marketai.backend.vo.dashboard.TrendDataVO;
import com.marketai.backend.vo.dashboard.TrendSeriesVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * ReportDataResolver 单元测试：校验各 block 输出的前端数据契约。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ReportDataResolver 单元测试")
class ReportDataResolverTest {

    @Mock
    private DashboardService dashboardService;

    @Mock
    private InsightReportMapper insightReportMapper;

    @Mock
    private PersonaMapper personaMapper;

    private ReportDataResolver resolver;
    private int order;

    @BeforeEach
    void setUp() {
        resolver = new ReportDataResolver(dashboardService, insightReportMapper, personaMapper, new ObjectMapper());
        order = 0;
    }

    private ReportBlock block(String type, Map<String, Object> config) {
        return ReportBlock.builder()
                .id(type + "_" + order)
                .type(type)
                .order(order++)
                .config(config == null ? new LinkedHashMap<>() : new LinkedHashMap<>(config))
                .data(new LinkedHashMap<>())
                .build();
    }

    private ReportSnapshot snapshot(List<ReportBlock> blocks) {
        return ReportSnapshot.builder()
                .reportId(1L)
                .projectId(2L)
                .title("测试报告")
                .description("描述")
                .coverConfig(new CoverConfig())
                .settings(new ReportSettings())
                .blocks(blocks)
                .version(1)
                .build();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> series(ReportBlock block) {
        return (List<Map<String, Object>>) block.getData().get("series");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> rows(ReportBlock block) {
        return (List<Map<String, Object>>) block.getData().get("rows");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> items(ReportBlock block) {
        return (List<Map<String, Object>>) block.getData().get("items");
    }

    private TrendDataVO trend() {
        return TrendDataVO.builder()
                .dates(List.of("2026-01-01"))
                .series(List.of(TrendSeriesVO.builder()
                        .name("搜索热度")
                        .data(List.of(10L))
                        .yaxisIndex(0)
                        .build()))
                .build();
    }

    private List<KeywordRankVO> keywords() {
        List<KeywordRankVO> list = new ArrayList<>();
        list.add(KeywordRankVO.builder().rank(1).keyword("AI").volume(100).deltaPercent(5.0).build());
        list.add(KeywordRankVO.builder().rank(2).keyword("大模型").volume(80).deltaPercent(-2.5).build());
        return list;
    }

    private MetricsVO metrics() {
        return MetricsVO.builder()
                .searchHeatIndex(MetricCardVO.builder().current(1000).delta(10).trend("up").build())
                .socialMentions(MetricCardVO.builder().current(500).delta(5).trend("up").build())
                .competitorActiveCount(MetricCardVO.builder().current(100).delta(1).trend("stable").build())
                .sentimentScore(MetricCardVO.builder().current(60).delta(2).trend("up").build())
                .build();
    }

    private InsightReport insight(String dimensions, String painPoints, String opportunities) {
        return InsightReport.builder()
                .id(9L)
                .projectId(2L)
                .status("completed")
                .marketFitScore(82)
                .dimensions(dimensions)
                .painPoints(painPoints)
                .opportunities(opportunities)
                .build();
    }

    @Test
    @DisplayName("trend_chart — categories 取 dates，series 保留名称与数据")
    void shouldResolveTrendChart() {
        when(dashboardService.getTrend(2L, "30d", "search,social")).thenReturn(trend());
        ReportBlock block = block("trend_chart", Map.of(
                "metrics", List.of("search", "social"),
                "timeRange", "30d"));

        resolver.resolve(snapshot(List.of(block)), List.of(block));

        assertThat(block.getData().get("categories")).isEqualTo(List.of("2026-01-01"));
        assertThat(series(block)).hasSize(1);
        assertThat(series(block).get(0).get("name")).isEqualTo("搜索热度");
        assertThat(series(block).get(0).get("data")).isEqualTo(List.of(10L));
    }

    @Test
    @DisplayName("bar_chart — 与趋势图共用时间序列，timeRange 缺省 30d")
    void shouldResolveBarChart() {
        when(dashboardService.getTrend(2L, "30d", "search")).thenReturn(trend());
        ReportBlock block = block("bar_chart", Map.of("metrics", List.of("search")));

        resolver.resolve(snapshot(List.of(block)), List.of(block));

        assertThat(block.getData().get("categories")).isEqualTo(List.of("2026-01-01"));
        assertThat(series(block).get(0).get("name")).isEqualTo("搜索热度");
    }

    @Test
    @DisplayName("pie_chart — series 来自关键词排行，name/value 正确")
    void shouldResolvePieChart() {
        when(dashboardService.getTopKeywords(2L, 10)).thenReturn(keywords());
        ReportBlock block = block("pie_chart", Map.of("metric", "social"));

        resolver.resolve(snapshot(List.of(block)), List.of(block));

        assertThat(series(block)).hasSize(2);
        assertThat(series(block).get(0).get("name")).isEqualTo("AI");
        assertThat(series(block).get(0).get("value")).isEqualTo(100L);
    }

    @Test
    @DisplayName("radar — indicators 至少 3 项，values 均在 0-100")
    @SuppressWarnings("unchecked")
    void shouldResolveRadarChart() {
        when(dashboardService.getMetrics(2L, "30d")).thenReturn(metrics());
        ReportBlock block = block("radar", Map.of());

        resolver.resolve(snapshot(List.of(block)), List.of(block));

        List<Map<String, Object>> indicators = (List<Map<String, Object>>) block.getData().get("indicators");
        List<Map<String, Object>> radarSeries = series(block);
        assertThat(indicators).hasSizeGreaterThanOrEqualTo(3);
        assertThat(radarSeries).hasSize(1);
        List<?> values = (List<?>) radarSeries.get(0).get("values");
        assertThat(values).allSatisfy(v -> assertThat(((Number) v).longValue()).isBetween(0L, 100L));
    }

    @Test
    @DisplayName("radar — config.metrics 至少 3 项时按它筛选指标")
    @SuppressWarnings("unchecked")
    void shouldFilterRadarIndicators() {
        when(dashboardService.getMetrics(2L, "30d")).thenReturn(metrics());
        ReportBlock block = block("radar", Map.of("metrics", List.of("search", "social", "sentiment")));

        resolver.resolve(snapshot(List.of(block)), List.of(block));

        List<Map<String, Object>> indicators = (List<Map<String, Object>>) block.getData().get("indicators");
        assertThat(indicators).extracting(i -> i.get("name"))
                .containsExactly("搜索热度", "社媒讨论", "情感值");
    }

    @Test
    @DisplayName("table — 默认列 指标/数值/变化 作为行 key")
    void shouldResolveTableWithDefaultColumns() {
        when(dashboardService.getTopKeywords(2L, 10)).thenReturn(keywords());
        ReportBlock block = block("table", Map.of());

        resolver.resolve(snapshot(List.of(block)), List.of(block));

        List<Map<String, Object>> rows = rows(block);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry("指标", "AI")
                .containsEntry("数值", 100L)
                .containsEntry("变化", 5.0);
    }

    @Test
    @DisplayName("table — 自定义 config.columns 作为行 key")
    void shouldResolveTableWithCustomColumns() {
        when(dashboardService.getTopKeywords(2L, 10)).thenReturn(keywords());
        ReportBlock block = block("table", Map.of("columns", List.of("关键词", "声量", "环比")));

        resolver.resolve(snapshot(List.of(block)), List.of(block));

        assertThat(rows(block).get(0)).containsEntry("关键词", "AI")
                .containsEntry("声量", 100L)
                .containsEntry("环比", 5.0);
    }

    @Test
    @DisplayName("persona — age 为数字，tags 取 goals 前 3 项")
    @SuppressWarnings("unchecked")
    void shouldResolvePersona() {
        Persona persona = Persona.builder()
                .id(3L)
                .projectId(2L)
                .name("林晓")
                .role("产品经理")
                .ageRange("25-34岁")
                .marketShare(new BigDecimal("32.5"))
                .goals("[\"提升效率\",\"数据驱动\",\"快速决策\",\"其他目标\"]")
                .quote("需要更快判断趋势")
                .build();
        when(personaMapper.selectList(any())).thenReturn(List.of(persona));
        ReportBlock block = block("persona", Map.of());

        resolver.resolve(snapshot(List.of(block)), List.of(block));

        List<Map<String, Object>> personas = (List<Map<String, Object>>) block.getData().get("personas");
        assertThat(personas).hasSize(1);
        assertThat(personas.get(0).get("age")).isEqualTo(25);
        assertThat((List<String>) personas.get(0).get("tags"))
                .containsExactly("提升效率", "数据驱动", "快速决策");
    }

    @Test
    @DisplayName("pain_points — severity high=5 / medium=3 / low=1")
    void shouldResolvePainPointsSeverity() {
        String painPoints = "[{\"title\":\"痛点1\",\"severity\":\"high\",\"description\":\"d1\",\"evidence\":[\"e1\"]},"
                + "{\"title\":\"痛点2\",\"severity\":\"medium\",\"description\":\"d2\"},"
                + "{\"title\":\"痛点3\",\"severity\":\"low\",\"description\":\"d3\"}]";
        when(insightReportMapper.selectOne(any())).thenReturn(insight(null, painPoints, null));
        ReportBlock block = block("pain_points", Map.of());

        resolver.resolve(snapshot(List.of(block)), List.of(block));

        List<Map<String, Object>> items = items(block);
        assertThat(items).extracting(i -> i.get("severity")).containsExactly(5, 3, 1);
        assertThat(items.get(0).get("title")).isEqualTo("痛点1");
    }

    @Test
    @DisplayName("opportunity_grid — title 取 name，impact/effort 按类型映射")
    void shouldResolveOpportunityGrid() {
        String opportunities = "[{\"name\":\"机会1\",\"type\":\"high_value\",\"description\":\"d1\"},"
                + "{\"name\":\"机会2\",\"type\":\"blue_ocean\"},"
                + "{\"name\":\"机会3\",\"type\":\"differentiation\"}]";
        when(insightReportMapper.selectOne(any())).thenReturn(insight(null, null, opportunities));
        ReportBlock block = block("opportunity_grid", Map.of());

        resolver.resolve(snapshot(List.of(block)), List.of(block));

        List<Map<String, Object>> items = items(block);
        assertThat(items).extracting(i -> i.get("title"))
                .containsExactly("机会1", "机会2", "机会3");
        assertThat(items).extracting(i -> i.get("impact")).containsExactly(5, 4, 3);
        assertThat(items).extracting(i -> i.get("effort")).containsExactly(3, 2, 4);
    }

    @Test
    @DisplayName("score — 取最新 completed insight 的 marketFitScore 与 dimensions")
    @SuppressWarnings("unchecked")
    void shouldResolveScore() {
        String dimensions = "{\"demandStrength\":80,\"competitionSaturation\":60,"
                + "\"growthPotential\":70,\"entryBarrier\":50}";
        when(insightReportMapper.selectOne(any())).thenReturn(insight(dimensions, null, null));
        ReportBlock block = block("score", Map.of());

        resolver.resolve(snapshot(List.of(block)), List.of(block));

        assertThat(block.getData().get("score")).isEqualTo(82);
        List<Map<String, Object>> breakdown = (List<Map<String, Object>>) block.getData().get("breakdown");
        assertThat(breakdown).hasSize(4);
        assertThat(breakdown).extracting(b -> b.get("name"))
                .containsExactly("需求强度", "竞争饱和度", "增长潜力", "进入壁垒");
    }

    @Test
    @DisplayName("rich_text — 清洗 script/img/style 后写回 config.html")
    void shouldSanitizeRichText() {
        ReportBlock block = block("rich_text", Map.of(
                "html", "<p>正文</p><script>alert(1)</script><img src=\"x\"><style>p{}</style>"));

        resolver.resolve(snapshot(List.of(block)), List.of(block));

        String html = (String) block.getConfig().get("html");
        assertThat(html).contains("正文").doesNotContain("script").doesNotContain("<img")
                .doesNotContain("<style");
    }

    @Test
    @DisplayName("无数据 — 不抛错，data 为空数组/空对象")
    void shouldNotFailWhenNoData() {
        when(dashboardService.getTrend(any(), any(), any())).thenReturn(null);
        when(dashboardService.getTopKeywords(any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(List.of());
        when(dashboardService.getMetrics(any(), any())).thenReturn(null);
        when(insightReportMapper.selectOne(any())).thenReturn(null);
        when(personaMapper.selectList(any())).thenReturn(List.of());
        List<ReportBlock> blocks = List.of(
                block("trend_chart", Map.of()),
                block("pie_chart", Map.of()),
                block("radar", Map.of()),
                block("table", Map.of()),
                block("score", Map.of()),
                block("persona", Map.of()),
                block("pain_points", Map.of()),
                block("opportunity_grid", Map.of()));

        resolver.resolve(snapshot(blocks), blocks);

        assertThat(blocks).allSatisfy(b -> {
            assertThat(b.getData()).isNotNull();
        });
    }
}
