package com.marketai.backend.ai.datasource.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.crawler.CrawlerHttpClient;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 微博热搜真实爬虫连接器
 *
 * 采集策略:
 *   1. 当日数据优先抓取微博公开实时热搜接口 (https://weibo.com/ajax/side/hotSearch)
 *   2. 历史日期与实时降级使用开源每日热搜快照 (justjavac/weibo-trending-hot-search)
 *   3. 大小写不敏感匹配关键词, 记录当日最高热度值以及命中的热搜话题列表到 rawData
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WeiboHotConnector implements DataSourceConnector {

    private static final String DEFAULT_ARCHIVE_URL =
            "https://raw.githubusercontent.com/justjavac/weibo-trending-hot-search/master/raw/";
    private static final String DEFAULT_LIVE_URL =
            "https://weibo.com/ajax/side/hotSearch";
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ISO_LOCAL_DATE;

    private final CrawlerHttpClient httpClient;
    private final ObjectMapper objectMapper;

    @Override public String getSourceName() { return "weibo"; }
    @Override public String getDisplayName() { return "微博热搜"; }
    @Override public String getCategory() { return "social"; }
    @Override public String getMetricType() { return "social_mentions"; }
    @Override public String getCrawlMode() { return "live"; }
    @Override public double getDefaultConfidence() { return 0.90; }

    @Override
    public String getDescription() {
        return "实时抓取微博热搜榜与历史热搜快照，自动匹配关键词关联话题与热度值";
    }

    @Override
    public List<String> getConfigFields() {
        return List.of("base_url", "live_url");
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate) {
        return fetch(keyword, startDate, endDate, Map.of());
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate, Map<String, Object> config) {
        String archiveBase = ensureTrailingSlash(getString(config, "base_url", "base-url", DEFAULT_ARCHIVE_URL));
        String liveUrl = getString(config, "live_url", "live-url", DEFAULT_LIVE_URL);

        log.info("[微博热搜] 开始采集: keyword={}, {} -> {}", keyword, startDate, endDate);
        List<TrendDataPoint> result = new ArrayList<>();
        LocalDate today = LocalDate.now();
        LocalDate current = startDate;

        while (!current.isAfter(endDate)) {
            try {
                if (current.equals(today)) {
                    TrendDataPoint livePoint = tryFetchLiveToday(keyword, current, liveUrl);
                    if (livePoint != null) {
                        result.add(livePoint);
                        current = current.plusDays(1);
                        continue;
                    }
                }
                result.add(fetchArchiveDay(keyword, current, archiveBase));
            } catch (Exception e) {
                log.warn("[微博热搜] 单日采集失败, 跳过: date={}, keyword={}, error={}",
                        current, keyword, e.getMessage());
            }
            current = current.plusDays(1);
        }

        log.info("[微博热搜] 采集完成: keyword={}, {} 条数据", keyword, result.size());
        return result;
    }

    /** 抓取微博实时热搜接口 */
    private TrendDataPoint tryFetchLiveToday(String keyword, LocalDate date, String liveUrl) {
        try {
            CrawlerHttpClient.HttpResult resp = httpClient.get(liveUrl, Map.of(
                    "Referer", "https://weibo.com/"
            ));
            if (!resp.isSuccessful()) return null;

            JsonNode realtime = objectMapper.readTree(resp.body()).path("data").path("realtime");
            if (!realtime.isArray() || realtime.isEmpty()) return null;

            String kwLower = keyword.toLowerCase(Locale.ROOT);
            long maxHot = 0;
            List<Map<String, Object>> matched = new ArrayList<>();

            for (JsonNode item : realtime) {
                String word = item.path("word").asText(item.path("note").asText(""));
                long hot = item.path("num").asLong(item.path("raw_hot").asLong(0));
                if (!word.isBlank() && word.toLowerCase(Locale.ROOT).contains(kwLower)) {
                    if (hot > maxHot) maxHot = hot;
                    if (matched.size() < 5) {
                        Map<String, Object> topic = new LinkedHashMap<>();
                        topic.put("title", word);
                        topic.put("hot", hot);
                        topic.put("rank", item.path("rank").asInt(0));
                        topic.put("category", item.path("category").asText(""));
                        matched.add(topic);
                    }
                }
            }

            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("mode", "weibo_live");
            raw.put("totalHotTopics", realtime.size());
            raw.put("matchedCount", matched.size());
            raw.put("matchedTopics", matched);

            return TrendDataPoint.builder()
                    .keyword(keyword)
                    .source(getSourceName())
                    .metricType(getMetricType())
                    .value(BigDecimal.valueOf(maxHot))
                    .confidence(BigDecimal.valueOf(0.95))
                    .dataDate(date)
                    .rawData(raw)
                    .build();
        } catch (Exception e) {
            log.debug("[微博热搜] 实时接口不可用, 将降级到历史快照: {}", e.getMessage());
            return null;
        }
    }

    private TrendDataPoint fetchArchiveDay(String keyword, LocalDate date, String archiveBase) throws Exception {
        String url = archiveBase + date.format(DATE_FMT) + ".json";
        CrawlerHttpClient.HttpResult resp = httpClient.get(url);
        if (!resp.isSuccessful()) {
            throw new IllegalStateException("HTTP " + resp.statusCode() + ": " + url);
        }

        JsonNode root = objectMapper.readTree(resp.body());
        String kwLower = keyword.toLowerCase(Locale.ROOT);
        long maxHot = 0;
        List<Map<String, Object>> matched = new ArrayList<>();

        for (JsonNode item : root) {
            String title;
            long hot;
            if (item.isObject()) {
                JsonNode titleNode = item.get("title");
                JsonNode hotNode = item.has("hot") ? item.get("hot") : item.get("hot_value");
                if (titleNode == null || hotNode == null) continue;
                title = titleNode.asText();
                hot = hotNode.asLong();
            } else if (item.isArray() && item.size() >= 3) {
                title = item.get(1).asText();
                hot = item.get(2).asLong();
            } else {
                continue;
            }
            if (title.toLowerCase(Locale.ROOT).contains(kwLower)) {
                if (hot > maxHot) maxHot = hot;
                if (matched.size() < 5) {
                    matched.add(Map.of("title", title, "hot", hot));
                }
            }
        }

        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("mode", "weibo_archive");
        raw.put("matchedCount", matched.size());
        if (!matched.isEmpty()) {
            raw.put("matchedTopics", matched);
        }

        return TrendDataPoint.builder()
                .keyword(keyword)
                .source(getSourceName())
                .metricType(getMetricType())
                .value(BigDecimal.valueOf(maxHot))
                .confidence(BigDecimal.valueOf(getDefaultConfidence()))
                .dataDate(date)
                .rawData(raw)
                .build();
    }

    @Override
    public boolean healthCheck() {
        return healthCheck(Map.of());
    }

    @Override
    public boolean healthCheck(Map<String, Object> config) {
        String liveUrl = getString(config, "live_url", "live-url", DEFAULT_LIVE_URL);
        try {
            CrawlerHttpClient.HttpResult liveResp = httpClient.get(liveUrl, Map.of("Referer", "https://weibo.com/"));
            if (liveResp.isSuccessful() && objectMapper.readTree(liveResp.body()).path("data").has("realtime")) {
                return true;
            }
        } catch (Exception ignored) {
            // 实时接口受限时回退校验快照仓库
        }

        String archiveBase = ensureTrailingSlash(getString(config, "base_url", "base-url", DEFAULT_ARCHIVE_URL));
        try {
            String url = archiveBase + LocalDate.now().minusDays(2).format(DATE_FMT) + ".json";
            CrawlerHttpClient.HttpResult resp = httpClient.get(url);
            return resp.isSuccessful() && !resp.body().isBlank() && objectMapper.readTree(resp.body()).isArray();
        } catch (Exception e) {
            log.warn("[微博热搜] 健康检查失败: {}", e.getMessage());
            return false;
        }
    }

    private String getString(Map<String, Object> config, String key1, String key2, String fallback) {
        if (config == null) return fallback;
        Object v = config.getOrDefault(key1, config.get(key2));
        if (v == null || String.valueOf(v).isBlank()) return fallback;
        return String.valueOf(v).trim();
    }

    private String ensureTrailingSlash(String url) {
        return url.endsWith("/") ? url : url + "/";
    }
}
