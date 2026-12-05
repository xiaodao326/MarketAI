package com.marketai.backend.ai.datasource.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.dto.ProjectFetchResult;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.util.DataSourceHttpException;
import com.marketai.backend.ai.datasource.util.HttpUtils;
import com.marketai.backend.entity.Project;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * NewsNow 热榜连接器（真实公开热榜）。
 *
 * <p>NewsNow 作为独立 sidecar 运行（默认 {@code http://localhost:4444}），本连接器只访问它，
 * 不直接抓取微博/知乎/百度页面。每个项目只请求每个平台一次热榜，再在标题、摘要与热度文案中
 * 匹配全部项目关键词，输出：</p>
 * <ul>
 *   <li>{@code social_mentions}：命中热榜条目数（真实热榜存在性，不是全量搜索指数）</li>
 *   <li>{@code social_rank}：命中条目中的最佳排名（无命中为 0）</li>
 * </ul>
 * <p>{@code raw_data} 保存命中的标题、链接、平台、排名与热度文案，便于审计。热榜是快照，
 * 只写入采集当天，不伪造历史区间。</p>
 */
@Slf4j
@Component
public class NewsNowHotListConnector implements DataSourceConnector {

    private static final String SOURCE_NAME = "newsnow";
    private static final String METRIC_MENTIONS = "social_mentions";
    private static final String METRIC_RANK = "social_rank";
    private static final String DEFAULT_BASE_URL = "http://localhost:4444";
    private static final String DEFAULT_PLATFORMS = "weibo,zhihu,baidu";
    private static final int MAX_RAW_ITEMS = 5;
    private static final BigDecimal CONFIDENCE = new BigDecimal("0.80");

    private final HttpUtils httpUtils;
    private final ObjectMapper objectMapper;
    private final String configuredBaseUrl;

    public NewsNowHotListConnector(HttpUtils httpUtils,
                                   ObjectMapper objectMapper,
                                   @Value("${marketai.datasource.newsnow.base-url:${MARKETAI_NEWSNOW_BASE_URL:}}")
                                   String configuredBaseUrl) {
        this.httpUtils = httpUtils;
        this.objectMapper = objectMapper;
        this.configuredBaseUrl = configuredBaseUrl;
    }

    @Override
    public String getSourceName() {
        return SOURCE_NAME;
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate) {
        return fetch(keyword, startDate, endDate, Map.of());
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate,
                                      Map<String, Object> config) {
        if (keyword == null || keyword.isBlank()) {
            return List.of();
        }
        return collectPoints(List.of(keyword), config).getPoints();
    }

    @Override
    public List<TrendDataPoint> fetchForProject(Project project, LocalDate startDate, LocalDate endDate,
                                                Map<String, Object> config) {
        return fetchForProjectResult(project, startDate, endDate, config).getPoints();
    }

    @Override
    public ProjectFetchResult fetchForProjectResult(Project project, LocalDate startDate, LocalDate endDate,
                                                    Map<String, Object> config) {
        if (project == null || project.getKeywords() == null) {
            return new ProjectFetchResult(List.of(), 0, null);
        }
        List<String> keywords = project.getKeywords().stream()
                .filter(keyword -> keyword != null && !keyword.isBlank())
                .toList();
        if (keywords.isEmpty()) {
            return new ProjectFetchResult(List.of(), 0, null);
        }
        return collectPoints(keywords, config);
    }

    @Override
    public boolean healthCheck() {
        return healthCheck(Map.of());
    }

    @Override
    public boolean healthCheck(Map<String, Object> config) {
        try {
            JsonNode root = fetchBoard(resolveBaseUrl(config), firstPlatform(resolvePlatforms(config)));
            return "success".equals(root.path("status").asText()) && root.path("items").isArray();
        } catch (RuntimeException e) {
            log.warn("[NewsNow] 健康检查失败: {}", e.getMessage());
            return false;
        }
    }

    /**
     * 拉取配置中的平台热榜，并按关键词聚合命中数/最佳排名。单个平台失败计入降级，
     * 全部平台失败时返回降级结果，避免把接口故障伪装成“无热榜”。
     */
    private ProjectFetchResult collectPoints(List<String> keywords, Map<String, Object> config) {
        String baseUrl = resolveBaseUrl(config);
        List<String> platforms = resolvePlatforms(config);
        LocalDate dataDate = LocalDate.now();

        List<BoardItem> matchedItems = new ArrayList<>();
        int degradedUnits = 0;
        int successUnits = 0;
        for (String platform : platforms) {
            try {
                JsonNode root = fetchBoard(baseUrl, platform);
                JsonNode items = root.path("items");
                if (!"success".equals(root.path("status").asText()) || !items.isArray()) {
                    degradedUnits++;
                    continue;
                }
                successUnits++;
                for (int i = 0; i < items.size(); i++) {
                    JsonNode item = items.get(i);
                    if (item == null || item.isNull()) {
                        continue;
                    }
                    String title = item.path("title").asText("");
                    String hover = item.path("extra").path("hover").asText("");
                    String info = item.path("extra").path("info").asText("");
                    String haystack = (title + " " + hover + " " + info).toLowerCase(Locale.ROOT);
                    for (String keyword : keywords) {
                        if (haystack.contains(keyword.toLowerCase(Locale.ROOT))) {
                            matchedItems.add(new BoardItem(platform, i + 1, title,
                                    item.path("url").asText(""), info.isBlank() ? hover : info, haystack));
                            break;
                        }
                    }
                }
            } catch (RuntimeException e) {
                degradedUnits++;
                log.warn("[NewsNow] 平台热榜抓取失败: platform={}, error={}", platform, e.getMessage());
            }
        }

        if (successUnits == 0) {
            return new ProjectFetchResult(List.of(), Math.max(1, degradedUnits), "NewsNow 热榜接口不可用");
        }

        List<TrendDataPoint> points = new ArrayList<>(keywords.size() * 2);
        for (String keyword : keywords) {
            List<BoardItem> matched = matchedItems.stream()
                    .filter(item -> item.matches(keyword))
                    .sorted(Comparator.comparingInt(BoardItem::rank))
                    .toList();
            long mentions = matched.size();
            long bestRank = matched.stream().mapToLong(BoardItem::rank).min().orElse(0);
            String rawData = buildRawData(matched);
            points.add(buildPoint(keyword, METRIC_MENTIONS, BigDecimal.valueOf(mentions), rawData, dataDate));
            points.add(buildPoint(keyword, METRIC_RANK, BigDecimal.valueOf(bestRank), rawData, dataDate));
        }
        return new ProjectFetchResult(points, degradedUnits,
                degradedUnits > 0 ? degradedUnits + " 个平台热榜抓取失败" : null);
    }

    private JsonNode fetchBoard(String baseUrl, String platform) {
        String url = baseUrl + "/api/s?id=" + URLEncoder.encode(platform, StandardCharsets.UTF_8);
        return httpUtils.getJson(url, Map.of());
    }

    private TrendDataPoint buildPoint(String keyword, String metricType, BigDecimal value,
                                      String rawData, LocalDate dataDate) {
        return TrendDataPoint.builder()
                .keyword(keyword)
                .source(SOURCE_NAME)
                .metricType(metricType)
                .value(value)
                .dataDate(dataDate)
                .rawData(rawData)
                .confidence(CONFIDENCE)
                .build();
    }

    private String buildRawData(List<BoardItem> matched) {
        if (matched.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (BoardItem item : matched.stream().limit(MAX_RAW_ITEMS).toList()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("platform", item.platform());
            row.put("rank", item.rank());
            row.put("title", item.title());
            row.put("url", item.url());
            row.put("hot", item.hot());
            rows.add(row);
        }
        try {
            return objectMapper.writeValueAsString(rows);
        } catch (Exception e) {
            log.warn("[NewsNow] raw_data 序列化失败: {}", e.getMessage());
            return null;
        }
    }

    private String resolveBaseUrl(Map<String, Object> config) {
        Object value = config == null ? null : config.get("base_url");
        String baseUrl = value == null ? null : String.valueOf(value).trim();
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = configuredBaseUrl == null ? "" : configuredBaseUrl.trim();
        }
        if (baseUrl.isBlank()) {
            baseUrl = DEFAULT_BASE_URL;
        }
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    private List<String> resolvePlatforms(Map<String, Object> config) {
        Object value = config == null ? null : config.get("platforms");
        String raw = value == null ? DEFAULT_PLATFORMS : String.valueOf(value);
        List<String> platforms = new ArrayList<>();
        for (String part : raw.split(",")) {
            String platform = part.trim();
            if (!platform.isEmpty() && !platforms.contains(platform)) {
                platforms.add(platform);
            }
        }
        return platforms.isEmpty() ? List.of(DEFAULT_PLATFORMS.split(",")) : platforms;
    }

    private String firstPlatform(List<String> platforms) {
        return platforms.isEmpty() ? "weibo" : platforms.get(0);
    }

    private record BoardItem(String platform, int rank, String title, String url, String hot,
                             String haystack) {
        boolean matches(String keyword) {
            String needle = keyword == null ? "" : keyword.toLowerCase(Locale.ROOT);
            return !needle.isBlank() && haystack != null && haystack.contains(needle);
        }
    }
}
