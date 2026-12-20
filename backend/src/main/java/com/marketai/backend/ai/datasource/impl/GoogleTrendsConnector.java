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
 * Google Trends 真实爬虫连接器
 *
 * 双模式采集:
 *   1. 配置了 api_key (SerpAPI) 时: 调用 SerpAPI google_trends TIMESERIES 获取 0-100 真实日曲线
 *   2. 未配置 api_key 时: 抓取 Google Trends 每日热搜 RSS + Google Autocomplete 搜索建议,
 *      结合热搜命中流量与长尾词建议数生成当日热度指标
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GoogleTrendsConnector implements DataSourceConnector {

    private static final String DEFAULT_SERPAPI_URL = "https://serpapi.com/search.json";
    private static final String DEFAULT_RSS_URL = "https://trends.google.com/trending/rss";
    private static final String DEFAULT_SUGGEST_URL = "https://suggestqueries.google.com/complete/search";
    private static final Pattern ITEM_PATTERN = Pattern.compile("<item>(.*?)</item>", Pattern.DOTALL);
    private static final Pattern TITLE_PATTERN = Pattern.compile("<title>(?:<!\\[CDATA\\[)?(.*?)(?:\\]\\]>)?</title>", Pattern.DOTALL);
    private static final Pattern TRAFFIC_PATTERN = Pattern.compile("<ht:approx_traffic>([^<]+)</ht:approx_traffic>");

    private final CrawlerHttpClient httpClient;
    private final ObjectMapper objectMapper;

    @Override public String getSourceName() { return "google_trends"; }
    @Override public String getDisplayName() { return "Google 趋势"; }
    @Override public String getCategory() { return "search"; }
    @Override public String getMetricType() { return "search_volume"; }
    @Override public String getCrawlMode() { return "hybrid"; }
    @Override public double getDefaultConfidence() { return 0.85; }

    @Override
    public String getDescription() {
        return "配置 SerpAPI api_key 时抓取 Google Trends 精确 0-100 时序曲线；未配置时抓取公开 Trending RSS 与搜索联想热度";
    }

    @Override
    public List<String> getConfigFields() {
        return List.of("api_key", "geo", "serpapi_url");
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate) {
        return fetch(keyword, startDate, endDate, Map.of());
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate, Map<String, Object> config) {
        String apiKey = getString(config, "api_key", "api-key", "");
        String geo = getString(config, "geo", "geo", "US");

        if (!apiKey.isBlank()) {
            return fetchViaSerpApi(keyword, startDate, endDate, config, apiKey, geo);
        }
        return fetchViaPublicTrends(keyword, endDate, config, geo);
    }

    private List<TrendDataPoint> fetchViaSerpApi(String keyword, LocalDate startDate, LocalDate endDate,
                                                 Map<String, Object> config, String apiKey, String geo) {
        String serpUrl = getString(config, "serpapi_url", "serpapi-url", DEFAULT_SERPAPI_URL);
        String url = serpUrl + "?engine=google_trends&data_type=TIMESERIES"
                + "&q=" + CrawlerHttpClient.urlEncode(keyword)
                + "&geo=" + CrawlerHttpClient.urlEncode(geo)
                + "&date=today+1-m"
                + "&api_key=" + CrawlerHttpClient.urlEncode(apiKey);
        try {
            CrawlerHttpClient.HttpResult resp = httpClient.get(url);
            if (!resp.isSuccessful()) {
                throw new IllegalStateException("SerpAPI HTTP " + resp.statusCode());
            }
            JsonNode timeline = objectMapper.readTree(resp.body())
                    .path("interest_over_time").path("timeline_data");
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

                points.add(TrendDataPoint.builder()
                        .keyword(keyword)
                        .source(getSourceName())
                        .metricType(getMetricType())
                        .value(BigDecimal.valueOf(value))
                        .confidence(BigDecimal.valueOf(0.95))
                        .dataDate(date)
                        .rawData(Map.of("mode", "google_serpapi", "geo", geo))
                        .build());
            }
            return points;
        } catch (Exception e) {
            throw new IllegalStateException("Google Trends (SerpAPI) 抓取失败: " + e.getMessage(), e);
        }
    }

    private List<TrendDataPoint> fetchViaPublicTrends(String keyword, LocalDate targetDate,
                                                      Map<String, Object> config, String geo) {
        String rssBase = getString(config, "rss_url", "rss-url", DEFAULT_RSS_URL);
        String suggestBase = getString(config, "suggest_url", "suggest-url", DEFAULT_SUGGEST_URL);

        String kwLower = keyword.toLowerCase(Locale.ROOT);
        List<Map<String, Object>> matchedTrends = new ArrayList<>();
        List<String> suggestions = new ArrayList<>();
        long trendTraffic = 0;
        boolean anySuccess = false;

        // 1. Google Trends 公开 Trending RSS
        try {
            String rssUrl = rssBase + "?geo=" + CrawlerHttpClient.urlEncode(geo);
            CrawlerHttpClient.HttpResult rssResp = httpClient.get(rssUrl);
            if (rssResp.isSuccessful() && rssResp.body().contains("<item>")) {
                anySuccess = true;
                Matcher itemMatcher = ITEM_PATTERN.matcher(rssResp.body());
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
            String sugUrl = suggestBase + "?client=firefox&q=" + CrawlerHttpClient.urlEncode(keyword);
            CrawlerHttpClient.HttpResult sugResp = httpClient.get(sugUrl);
            if (sugResp.isSuccessful()) {
                anySuccess = true;
                JsonNode arr = objectMapper.readTree(sugResp.body());
                if (arr.isArray() && arr.size() >= 2 && arr.get(1).isArray()) {
                    for (JsonNode s : arr.get(1)) {
                        String text = s.asText("");
                        if (!text.isBlank()) suggestions.add(text);
                    }
                }
            }
        } catch (Exception e) {
            log.debug("[GoogleTrends] Suggest 抓取失败: {}", e.getMessage());
        }

        if (!anySuccess) {
            throw new IllegalStateException("Google 公开趋势接口不可达, 可配置 SerpAPI api_key");
        }

        // 归一化到 Google Trends 0-100 热度区间 (热搜命中优先, 否则按联想词数量 0-10 映射到 0-80)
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
                .source(getSourceName())
                .metricType(getMetricType())
                .value(BigDecimal.valueOf(score))
                .confidence(BigDecimal.valueOf(0.75))
                .dataDate(targetDate)
                .rawData(raw)
                .build());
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

    @Override
    public boolean healthCheck() {
        return healthCheck(Map.of());
    }

    @Override
    public boolean healthCheck(Map<String, Object> config) {
        String apiKey = getString(config, "api_key", "api-key", "");
        if (!apiKey.isBlank()) {
            String serpUrl = getString(config, "serpapi_url", "serpapi-url", DEFAULT_SERPAPI_URL);
            try {
                CrawlerHttpClient.HttpResult resp = httpClient.get(
                        serpUrl + "?engine=google_trends&q=ai&data_type=TIMESERIES&api_key=" + CrawlerHttpClient.urlEncode(apiKey));
                return resp.isSuccessful();
            } catch (Exception e) {
                log.warn("[GoogleTrends] SerpAPI 健康检查失败: {}", e.getMessage());
                return false;
            }
        }
        String suggestBase = getString(config, "suggest_url", "suggest-url", DEFAULT_SUGGEST_URL);
        try {
            CrawlerHttpClient.HttpResult resp = httpClient.get(suggestBase + "?client=firefox&q=ai");
            return resp.isSuccessful() && objectMapper.readTree(resp.body()).isArray();
        } catch (Exception e) {
            log.warn("[GoogleTrends] 健康检查失败: {}", e.getMessage());
            return false;
        }
    }

    private String getString(Map<String, Object> config, String key1, String key2, String fallback) {
        if (config == null) return fallback;
        Object v = config.getOrDefault(key1, config.get(key2));
        if (v == null || String.valueOf(v).isBlank()) return fallback;
        return String.valueOf(v).trim();
    }
}
