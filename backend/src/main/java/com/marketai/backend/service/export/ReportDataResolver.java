package com.marketai.backend.service.export;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.dto.export.ReportSnapshot;
import com.marketai.backend.dto.report.ReportBlock;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 报告数据解析器：按 block 类型从仪表盘/洞察/画像数据源填充 {@code block.data}。
 * 单块解析失败只记录 WARN 并清空该块数据，绝不中断整份报告的渲染。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReportDataResolver {

    private static final String DEFAULT_TIME_RANGE = "30d";
    private static final int KEYWORD_LIMIT = 10;
    private static final List<String> DEFAULT_TABLE_COLUMNS = List.of("指标", "数值", "变化");
    private static final Pattern FIRST_NUMBER = Pattern.compile("(\\d+)");

    /** 富文本白名单：保留基础排版，移除图片/脚本/样式 */
    private static final Safelist RICH_TEXT_SAFELIST =
            Safelist.relaxed().removeTags("img", "script", "style");

    /** 雷达图四项指标：key 用于 config.metrics 筛选，label 用于展示 */
    private static final List<MetricDefinition> RADAR_METRICS = List.of(
            new MetricDefinition("search", "搜索热度"),
            new MetricDefinition("social", "社媒讨论"),
            new MetricDefinition("competitor", "竞品活跃"),
            new MetricDefinition("sentiment", "情感值"));

    private final DashboardService dashboardService;
    private final InsightReportMapper insightReportMapper;
    private final PersonaMapper personaMapper;
    private final ObjectMapper objectMapper;

    /**
     * 逐块解析数据。
     */
    public void resolve(ReportSnapshot snapshot, List<ReportBlock> blocks) {
        if (blocks == null || blocks.isEmpty()) {
            return;
        }
        Long projectId = snapshot != null ? snapshot.getProjectId() : null;
        for (ReportBlock block : blocks) {
            if (block == null || block.getType() == null) {
                continue;
            }
            try {
                resolveBlock(projectId, block);
            } catch (Exception e) {
                log.warn("[ReportDataResolver] 解析内容块失败, reportId={}, blockId={}, type={}",
                        snapshot != null ? snapshot.getReportId() : null,
                        block.getId(), block.getType(), e);
                block.setData(new LinkedHashMap<>());
            }
        }
    }

    private void resolveBlock(Long projectId, ReportBlock block) {
        if (block.getData() == null) {
            block.setData(new LinkedHashMap<>());
        }
        switch (block.getType()) {
            case "trend_chart", "bar_chart" -> resolveTrend(projectId, block);
            case "pie_chart" -> resolvePie(projectId, block);
            case "radar" -> resolveRadar(projectId, block);
            case "table" -> resolveTable(projectId, block);
            case "score" -> resolveScore(projectId, block);
            case "persona" -> resolvePersona(projectId, block);
            case "pain_points" -> resolvePainPoints(projectId, block);
            case "opportunity_grid" -> resolveOpportunities(projectId, block);
            case "ai_insight" -> resolveAiInsight(block);
            case "rich_text" -> sanitizeRichText(block);
            default -> {
                // cover / page_break 无 data
            }
        }
    }

    private void resolveTrend(Long projectId, ReportBlock block) {
        String timeRange = readTimeRange(block.getConfig());
        String metrics = joinMetrics(block.getConfig().get("metrics"));
        TrendDataVO trend = dashboardService.getTrend(projectId, timeRange, metrics);

        List<String> categories = new ArrayList<>();
        List<Map<String, Object>> series = new ArrayList<>();
        if (trend != null) {
            if (trend.getDates() != null) {
                categories.addAll(trend.getDates());
            }
            if (trend.getSeries() != null) {
                for (TrendSeriesVO source : trend.getSeries()) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("name", source.getName());
                    item.put("data", source.getData() != null ? source.getData() : List.of());
                    series.add(item);
                }
            }
        }
        block.getData().put("categories", categories);
        block.getData().put("series", series);
    }

    private void resolvePie(Long projectId, ReportBlock block) {
        List<KeywordRankVO> keywords = dashboardService.getTopKeywords(projectId, KEYWORD_LIMIT);
        List<Map<String, Object>> series = new ArrayList<>();
        if (keywords != null) {
            for (KeywordRankVO keyword : keywords) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("name", keyword.getKeyword());
                item.put("value", keyword.getVolume());
                series.add(item);
            }
        }
        block.getData().put("series", series);
    }

    private void resolveRadar(Long projectId, ReportBlock block) {
        MetricsVO metrics = dashboardService.getMetrics(projectId, readTimeRange(block.getConfig()));
        List<MetricValue> all = new ArrayList<>();
        if (metrics != null) {
            all.add(new MetricValue(RADAR_METRICS.get(0), current(metrics.getSearchHeatIndex())));
            all.add(new MetricValue(RADAR_METRICS.get(1), current(metrics.getSocialMentions())));
            all.add(new MetricValue(RADAR_METRICS.get(2), current(metrics.getCompetitorActiveCount())));
            all.add(new MetricValue(RADAR_METRICS.get(3), current(metrics.getSentimentScore())));
        }

        // config.metrics 至少 3 项时按其筛选，筛选后不足 3 项则回退全部四项
        List<String> requested = readStringList(block.getConfig().get("metrics"));
        List<MetricValue> selected = all;
        if (requested.size() >= 3) {
            List<MetricValue> filtered = all.stream()
                    .filter(v -> requested.contains(v.definition().key()))
                    .toList();
            if (filtered.size() >= 3) {
                selected = filtered;
            }
        }

        long max = all.stream().mapToLong(MetricValue::value).max().orElse(0L);
        List<Map<String, Object>> indicators = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        for (MetricValue metric : selected) {
            indicators.add(indicator(metric.definition().label()));
            values.add(normalize(metric, max));
        }

        Map<String, Object> radarSeries = new LinkedHashMap<>();
        radarSeries.put("name", "指标");
        radarSeries.put("values", values);

        block.getData().put("indicators", indicators);
        block.getData().put("series", List.of(radarSeries));
    }

    private Map<String, Object> indicator(String name) {
        Map<String, Object> indicator = new LinkedHashMap<>();
        indicator.put("name", name);
        indicator.put("max", 100);
        return indicator;
    }

    /** 情感值本身 0-100 直接使用；其余计数类按四项最大值归一化到 0-100 */
    private long normalize(MetricValue metric, long max) {
        String key = metric.definition().key();
        if ("sentiment".equals(key)) {
            return clamp(metric.value(), 0, 100);
        }
        if (max <= 0) {
            return 0;
        }
        return Math.round(metric.value() * 100.0 / max);
    }

    private void resolveTable(Long projectId, ReportBlock block) {
        List<String> columns = readStringList(block.getConfig().get("columns"));
        if (columns.isEmpty()) {
            columns = DEFAULT_TABLE_COLUMNS;
        }
        // 归一化列配置，保证前端与导出读取到同一份列名
        block.getConfig().put("columns", columns);

        List<KeywordRankVO> keywords = dashboardService.getTopKeywords(projectId, KEYWORD_LIMIT);
        List<Map<String, Object>> rows = new ArrayList<>();
        if (keywords != null) {
            for (KeywordRankVO keyword : keywords) {
                List<Object> values = List.of(keyword.getKeyword(), keyword.getVolume(), keyword.getDeltaPercent());
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 0; i < columns.size(); i++) {
                    row.put(columns.get(i), i < values.size() ? values.get(i) : "");
                }
                rows.add(row);
            }
        }
        block.getData().put("rows", rows);
    }

    private void resolveScore(Long projectId, ReportBlock block) {
        InsightReport insight = latestInsight(projectId);
        if (insight == null) {
            return;
        }
        block.getData().put("score", insight.getMarketFitScore());

        List<Map<String, Object>> breakdown = new ArrayList<>();
        Map<String, Object> dimensions = parseJson(insight.getDimensions(),
                new TypeReference<Map<String, Object>>() { });
        if (dimensions != null) {
            addBreakdown(breakdown, "需求强度", dimensions.get("demandStrength"));
            addBreakdown(breakdown, "竞争饱和度", dimensions.get("competitionSaturation"));
            addBreakdown(breakdown, "增长潜力", dimensions.get("growthPotential"));
            addBreakdown(breakdown, "进入壁垒", dimensions.get("entryBarrier"));
        }
        block.getData().put("breakdown", breakdown);
    }

    private void addBreakdown(List<Map<String, Object>> breakdown, String name, Object value) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("name", name);
        item.put("value", value != null ? value : 0);
        breakdown.add(item);
    }

    private void resolvePersona(Long projectId, ReportBlock block) {
        List<Persona> personas = personaMapper.selectList(
                new LambdaQueryWrapper<Persona>().eq(Persona::getProjectId, projectId));
        List<Map<String, Object>> result = new ArrayList<>();
        if (personas != null) {
            for (Persona persona : personas) {
                List<String> goals = parseJson(persona.getGoals(),
                        new TypeReference<List<String>>() { });
                List<String> tags = goals == null ? List.of()
                        : goals.stream().limit(3).toList();

                Map<String, Object> item = new LinkedHashMap<>();
                item.put("name", persona.getName());
                item.put("role", persona.getRole());
                item.put("age", parseAge(persona.getAgeRange()));
                item.put("ageRange", persona.getAgeRange());
                item.put("marketShare", persona.getMarketShare());
                item.put("tags", tags);
                item.put("quote", persona.getQuote());
                item.put("goals", goals == null ? List.of() : goals);
                result.add(item);
            }
        }
        block.getData().put("personas", result);
    }

    private void resolvePainPoints(Long projectId, ReportBlock block) {
        InsightReport insight = latestInsight(projectId);
        if (insight == null) {
            return;
        }
        List<Map<String, Object>> source = parseJson(insight.getPainPoints(),
                new TypeReference<List<Map<String, Object>>>() { });
        List<Map<String, Object>> items = new ArrayList<>();
        if (source != null) {
            for (Map<String, Object> pain : source) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("title", pain.get("title"));
                item.put("severity", severityValue(pain.get("severity")));
                item.put("description", pain.get("description"));
                Object evidence = pain.get("evidence");
                item.put("evidence", evidence != null ? evidence : List.of());
                items.add(item);
            }
        }
        block.getData().put("items", items);
    }

    private void resolveOpportunities(Long projectId, ReportBlock block) {
        InsightReport insight = latestInsight(projectId);
        if (insight == null) {
            return;
        }
        List<Map<String, Object>> source = parseJson(insight.getOpportunities(),
                new TypeReference<List<Map<String, Object>>>() { });
        List<Map<String, Object>> items = new ArrayList<>();
        if (source != null) {
            for (Map<String, Object> opportunity : source) {
                String type = opportunity.get("type") instanceof String s ? s : "";
                int[] impactEffort = impactEffort(type);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("title", opportunity.get("name"));
                item.put("impact", impactEffort[0]);
                item.put("effort", impactEffort[1]);
                item.put("description", opportunity.get("description"));
                Object tags = opportunity.get("tags");
                item.put("tags", tags != null ? tags : List.of());
                items.add(item);
            }
        }
        block.getData().put("items", items);
    }

    /** 机会类型到影响/成本等级的映射：high_value=5/3、blue_ocean=4/2、differentiation=3/4 */
    private int[] impactEffort(String type) {
        return switch (type) {
            case "high_value" -> new int[]{5, 3};
            case "blue_ocean" -> new int[]{4, 2};
            case "differentiation" -> new int[]{3, 4};
            default -> new int[]{3, 3};
        };
    }

    private void resolveAiInsight(ReportBlock block) {
        Object content = block.getConfig().get("content");
        if (content instanceof String text && !text.isBlank()) {
            block.getData().put("content", text);
        }
    }

    private void sanitizeRichText(ReportBlock block) {
        Object html = block.getConfig().get("html");
        if (html instanceof String text && !text.isBlank()) {
            block.getConfig().put("html", Jsoup.clean(text, RICH_TEXT_SAFELIST));
        }
    }

    private InsightReport latestInsight(Long projectId) {
        return insightReportMapper.selectOne(new LambdaQueryWrapper<InsightReport>()
                .eq(InsightReport::getProjectId, projectId)
                .eq(InsightReport::getStatus, "completed")
                .orderByDesc(InsightReport::getCompletedAt)
                .last("LIMIT 1"));
    }

    private String readTimeRange(Map<String, Object> config) {
        Object value = config.get("timeRange");
        return value instanceof String text && !text.isBlank() ? text : DEFAULT_TIME_RANGE;
    }

    /** 将 config.metrics 数组拼成逗号分隔参数，缺失返回 null（由仪表盘返回全部指标） */
    private String joinMetrics(Object value) {
        List<String> metrics = readStringList(value);
        return metrics.isEmpty() ? null : String.join(",", metrics);
    }

    private List<String> readStringList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof String text && !text.isBlank()) {
                result.add(text);
            }
        }
        return result;
    }

    private Integer parseAge(String ageRange) {
        if (ageRange == null || ageRange.isBlank()) {
            return null;
        }
        Matcher matcher = FIRST_NUMBER.matcher(ageRange);
        return matcher.find() ? Integer.valueOf(matcher.group(1)) : null;
    }

    private int severityValue(Object severity) {
        if (!(severity instanceof String text)) {
            return 0;
        }
        return switch (text.toLowerCase()) {
            case "high" -> 5;
            case "medium" -> 3;
            case "low" -> 1;
            default -> 0;
        };
    }

    private long current(MetricCardVO card) {
        return card != null ? card.getCurrent() : 0L;
    }

    private long clamp(long value, long min, long max) {
        return Math.max(min, Math.min(max, value));
    }

    private <T> T parseJson(String json, TypeReference<T> type) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception e) {
            log.warn("[ReportDataResolver] JSON 解析失败: {}", e.getMessage());
            return null;
        }
    }

    private record MetricDefinition(String key, String label) {
    }

    private record MetricValue(MetricDefinition definition, long value) {
    }
}
