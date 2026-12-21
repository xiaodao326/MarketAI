package com.marketai.backend.ai.datasource.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.util.ConnectorUrlValidator;
import com.marketai.backend.ai.datasource.util.DataSourceHttpException;
import com.marketai.backend.ai.datasource.util.HttpUtils;
import com.marketai.backend.ai.datasource.util.SourceRateLimiter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Google Trends 真实爬虫连接器。
 *
 * <p>双模式真实采集（不伪造假数据）：</p>
 * <ol>
 *   <li>配置了 {@code api_key} (SerpAPI) 时：调用 SerpAPI {@code google_trends} TIMESERIES 获取 0-100 真实日曲线</li>
 *   <li>未配置 {@code api_key} 时：抓取 Google Trends 每日热搜 RSS + Google Autocomplete 搜索联想词，
 *       结合热搜命中流量与长尾词建议广度生成当日热度信号</li>
 * </ol>
 */
@Slf4j
@Component
public class GoogleTrendsConnector implements DataSourceConnector {

    private static final String SOURCE_NAME = "google_trends";
    private static final String METRIC_TYPE = "search_volume";
    private static final String DEFAULT_SERPAPI_URL = "https://serpapi.com/search.json";
    private static final String DEFAULT_RSS_URL = "https://trends.google.com/trending/rss";
    private static final String DEFAULT_SUGGEST_URL = "https://suggestqueries.google.com/complete/search";
    private static final int DEFAULT_RATE_LIMIT_PER_MINUTE = 20;

    private static final Pattern ITEM_PATTERN = Pattern.compile("<item>(.*?)</item>", Pattern.DOTALL);
    private static final Pattern TITLE_PATTERN = Pattern.compile("<title>(?:<!\\[CDATA\\[)?(.*?)(?:\\]\\]>)?</title>", Pattern.DOTALL);
    private static final Pattern TRAFFIC_PATTERN = Pattern.compile("<ht:approx_traffic>([^<]+)</ht:approx_traffic>");

    private final HttpUtils httpUtils;
    private final ObjectMapper objectMapper;
    private final SourceRateLimiter rateLimiter;
    private final boolean validateUrls;

    @Autowired
    public GoogleTrendsConnector(HttpUtils httpUtils,
                                 ObjectMapper objectMapper,
                                 SourceRateLimiter rateLimiter) {
        this(httpUtils, objectMapper, rateLimiter, true);
    }

    /** 测试专用：允许指向本地 MockWebServer */
    GoogleTrendsConnector(HttpUtils httpUtils,
                          ObjectMapper objectMapper,
                          SourceRateLimiter rateLimiter,
                          boolean validateUrls) {
        this.httpUtils = httpUtils;
        this.objectMapper = objectMapper;
        this.rateLimiter = rateLimiter;
        this.validateUrls = validateUrls;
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
        String apiKey = getString(config, "api_key", "api-key", "");
        String geo = getString(config, "geo", "geo", "US");
        int rateLimit = resolveRateLimit(config);

        if (!apiKey.isBlank()) {
            return fetchViaSerpApi(keyword.trim(), startDate, endDate, config, apiKey, geo, rateLimit);
        }
        return fetchViaPublicTrends(keyword.trim(), endDate, config, geo, rateLimit);
    }

    private List<TrendDataPoint> fetchViaSerpApi(String keyword, LocalDate startDate, LocalDate endDate,
                                                 Map<String, Object> config, String apiKey, String geo,
                                                 int rateLimit) {
        String serpUrl = validateUrl(getString(config, "serpapi_url", "serpapi-url", DEFAULT_SERPAPI_URL));
        String url = serpUrl + "?engine=google_trends&data_type=TIMESERIES"
                + "&q=" + HttpUtils.urlEncode(keyword)
                + "&geo=" + HttpUtils.urlEncode(geo)
                + "&date=today+1-m"
                + "&api_key=" + HttpUtils.urlEncode(apiKey);
        try {
            rateLimiter.acquire(SOURCE_NAME, rateLimit);
            JsonNode root = httpUtils.getJson(url, Map.of());
            JsonNode timeline = root.path("interest_over_time").path("timeline_data");
            if (!timeline.isArray()) {
                throw new IllegalStateException("SerpAPI 响应缺少 timeline_data");
            }

            List<TrendDataPoint> points = new ArrayList<>();
            for (JsonNode item : timeline) {
                long ts = item.path("timestamp").asLong(0);
                if (ts <= 0) continue;
                LocalDate date = Instant.ofEpochSecond(ts).atZone(ZoneOffset.UTC).toLocalDate();
                if (date.isBefore(startDate) || date.isAfter(endDate)) continue;

                int value = 0;
                JsonNode vals = item.path("values");
                if (vals.isArray() && !vals.isEmpty()) {
                    value = vals.get(0).path("extracted_value").asInt(0);
                }

                Map<String, Object> raw = new LinkedHashMap<>();
                raw.put("mode", "google_serpapi");
                raw.put("geo", geo);

                points.add(TrendDataPoint.builder()
                        .keyword(keyword)
                        .source(SOURCE_NAME)
                        .metricType(METRIC_TYPE)
                        .value(BigDecimal.valueOf(value))
                        .confidence(new BigDecimal("0.95"))
                        .dataDate(date)
                        .rawData(toJson(raw))
                        .build());
            }
            return points;
        } catch (DataSourceHttpException e) {
            throw new IllegalStateException("SerpAPI HTTP " + e.getStatusCode() + ": " + e.getMessage(), e);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Google Trends (SerpAPI) 抓取失败: " + e.getMessage(), e);
        }
    }

    private List<TrendDataPoint> fetchViaPublicTrends(String keyword, LocalDate targetDate,
                                                      Map<String, Object> config, String geo,
                                                      int rateLimit) {
        String rssBase = validateUrl(getString(config, "rss_url", "rss-url", DEFAULT_RSS_URL));
        String suggestBase = validateUrl(getString(config, "suggest_url", "suggest-url", DEFAULT_SUGGEST_URL));

        String kwLower = keyword.toLowerCase(Locale.ROOT);
        List<Map<String, Object>> matchedTrends = new ArrayList<>();
        List<String> suggestions = new ArrayList<>();
        long trendTraffic = 0;
        boolean anySuccess = false;

        // 1. Google Trends 公开 Trending RSS
        try {
            rateLimiter.acquire(SOURCE_NAME, rateLimit);
            String rssUrl = rssBase + "?geo=" + HttpUtils.urlEncode(geo);
            String rssBody = httpUtils.getXml(rssUrl, Map.of());
            if (rssBody != null && rssBody.contains("<item>")) {
                anySuccess = true;
                Matcher itemMatcher = ITEM_PATTERN.matcher(rssBody);
                while (itemMatcher.find()) {
                    String block = itemMatcher.group(1);
                    String title = extractGroup(TITLE_PATTERN, block);
                    String trafficStr = extractGroup(TRAFFIC_PATTERN, block);
                    if (title.toLowerCase(Locale.ROOT).contains(kwLower)) {
                        long t = parseApproxTraffic(trafficStr);
                        trendTraffic += t;
                        if (matchedTrends.size() < 5) {
                            matchedTrends.add(Map.of("title", title, "approxTraffic", trafficStr));
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.debug("[GoogleTrends] RSS 抓取失败: {}", e.getMessage());
        }

        // 2. Google Autocomplete 搜索联想词
        try {
            rateLimiter.acquire(SOURCE_NAME, rateLimit);
            String sugUrl = suggestBase + "?client=firefox&q=" + HttpUtils.urlEncode(keyword);
            JsonNode arr = httpUtils.getJson(sugUrl, Map.of());
            anySuccess = true;
            if (arr.isArray() && arr.size() >= 2 && arr.get(1).isArray()) {
                for (JsonNode s : arr.get(1)) {
                    String text = s.asText("");
                    if (!text.isBlank()) {
                        suggestions.add(text);
                    }
                }
            }
        } catch (Exception e) {
            log.debug("[GoogleTrends] Suggest 抓取失败: {}", e.getMessage());
        }

        if (!anySuccess) {
            throw new IllegalStateException("Google 公开趋势接口不可达，可配置 SerpAPI api_key");
        }

        int score = trendTraffic > 0
                ? (int) Math.min(100, 60 + Math.round(Math.log10(Math.max(10, trendTraffic)) * 8))
                : Math.min(80, suggestions.size() * 8);

        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("mode", "google_public");
        raw.put("geo", geo);
        raw.put("matchedTrends", matchedTrends);
        raw.put("suggestionsCount", suggestions.size());
        raw.put("suggestions", suggestions);

        return List.of(TrendDataPoint.builder()
                .keyword(keyword)
                .source(SOURCE_NAME)
                .metricType(METRIC_TYPE)
                .value(BigDecimal.valueOf(score))
                .confidence(new BigDecimal("0.75"))
                .dataDate(targetDate)
                .rawData(toJson(raw))
                .build());
    }

    @Override
    public boolean healthCheck() {
        return healthCheck(Map.of());
    }

    @Override
    public boolean healthCheck(Map<String, Object> config) {
        String apiKey = getString(config, "api_key", "api-key", "");
        if (!apiKey.isBlank()) {
            try {
                String serpUrl = validateUrl(getString(config, "serpapi_url", "serpapi-url", DEFAULT_SERPAPI_URL));
                httpUtils.getJson(
                        serpUrl + "?engine=google_trends&q=ai&data_type=TIMESERIES&api_key=" + HttpUtils.urlEncode(apiKey),
                        Map.of());
                return true;
            } catch (Exception e) {
                log.warn("[GoogleTrends] SerpAPI 健康检查失败: {}", e.getMessage());
                return false;
            }
        }
        try {
            String suggestBase = validateUrl(getString(config, "suggest_url", "suggest-url", DEFAULT_SUGGEST_URL));
            JsonNode arr = httpUtils.getJson(suggestBase + "?client=firefox&q=ai", Map.of());
            return arr.isArray();
        } catch (Exception e) {
            log.warn("[GoogleTrends] 健康检查失败: {}", e.getMessage());
            return false;
        }
    }

    private String validateUrl(String url) {
        return validateUrls ? ConnectorUrlValidator.requireSafeUrl(SOURCE_NAME, url) : url;
    }

    private String extractGroup(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1).trim() : "";
    }

    private long parseApproxTraffic(String raw) {
        if (raw == null || raw.isBlank()) return 0L;
        String clean = raw.replaceAll("[^0-9KMkm]", "").toUpperCase(Locale.ROOT);
        if (clean.isEmpty()) return 0L;
        try {
            if (clean.endsWith("M")) {
                return Long.parseLong(clean.substring(0, clean.length() - 1)) * 1_000_000L;
            }
            if (clean.endsWith("K")) {
                return Long.parseLong(clean.substring(0, clean.length() - 1)) * 1_000L;
            }
            return Long.parseLong(clean);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private int resolveRateLimit(Map<String, Object> config) {
        Object value = config == null ? null : config.get("rate_limit_per_minute");
        if (value instanceof Number n) return Math.max(1, n.intValue());
        if (value != null) {
            try { return Math.max(1, Integer.parseInt(String.valueOf(value))); } catch (NumberFormatException ignored) {}
        }
        return DEFAULT_RATE_LIMIT_PER_MINUTE;
    }

    private String getString(Map<String, Object> config, String key1, String key2, String fallback) {
        if (config == null) return fallback;
        Object v = config.getOrDefault(key1, config.get(key2));
        if (v == null || String.valueOf(v).isBlank()) return fallback;
        return String.valueOf(v).trim();
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}
