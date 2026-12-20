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
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Twitter/X API v2 真实连接器
 *
 * 对接端点: GET /2/tweets/counts/recent?query={keyword}&granularity=day
 * 认证方式: Bearer Token (配置项 bearer_token)
 * 说明: Twitter/X v2 搜索与计数端点均要求有效 Bearer Token, 未配置时明确报错提示, 不伪造假数据
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TwitterConnector implements DataSourceConnector {

    private static final String DEFAULT_BASE_URL = "https://api.twitter.com/2";

    private final CrawlerHttpClient httpClient;
    private final ObjectMapper objectMapper;

    @Override public String getSourceName() { return "twitter"; }
    @Override public String getDisplayName() { return "Twitter/X"; }
    @Override public String getCategory() { return "social"; }
    @Override public String getMetricType() { return "social_mentions"; }
    @Override public String getCrawlMode() { return "api_key"; }
    @Override public double getDefaultConfidence() { return 0.95; }

    @Override
    public String getDescription() {
        return "对接 X (Twitter) API v2 /tweets/counts/recent，精准统计关键词每日推文提及量，需配置 Bearer Token";
    }

    @Override
    public List<String> getConfigFields() {
        return List.of("base_url", "bearer_token");
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate) {
        return fetch(keyword, startDate, endDate, Map.of());
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate, Map<String, Object> config) {
        String bearer = getString(config, "bearer_token", "bearer-token", "");
        if (bearer.isBlank()) {
            throw new IllegalStateException("Twitter/X 需要先在数据源配置中填写有效的 bearer_token");
        }

        String baseUrl = trimTrailingSlash(getString(config, "base_url", "base-url", DEFAULT_BASE_URL));
        // Twitter recent counts 接口仅支持近 7 天窗口
        LocalDate effectiveStart = startDate.isBefore(LocalDate.now().minusDays(6))
                ? LocalDate.now().minusDays(6)
                : startDate;
        String startIso = effectiveStart.atStartOfDay().atOffset(ZoneOffset.UTC).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        String url = baseUrl + "/tweets/counts/recent?query=" + CrawlerHttpClient.urlEncode(keyword)
                + "&granularity=day&start_time=" + CrawlerHttpClient.urlEncode(startIso);

        try {
            CrawlerHttpClient.HttpResult resp = httpClient.get(url, Map.of("Authorization", "Bearer " + bearer));
            if (resp.statusCode() == 401 || resp.statusCode() == 403) {
                throw new IllegalStateException("Twitter/X Bearer Token 无效或无 API v2 权限 (HTTP " + resp.statusCode() + ")");
            }
            if (!resp.isSuccessful()) {
                throw new IllegalStateException("Twitter/X API HTTP " + resp.statusCode());
            }

            JsonNode root = objectMapper.readTree(resp.body());
            JsonNode data = root.path("data");
            List<TrendDataPoint> points = new ArrayList<>();

            if (data.isArray()) {
                for (JsonNode bucket : data) {
                    String startStr = bucket.path("start").asText("");
                    long count = bucket.path("tweet_count").asLong(0);
                    if (startStr.isBlank()) continue;
                    LocalDate date = OffsetDateTime.parse(startStr).toLocalDate();
                    if (date.isBefore(startDate) || date.isAfter(endDate)) continue;

                    Map<String, Object> raw = new LinkedHashMap<>();
                    raw.put("mode", "twitter_v2_counts");
                    raw.put("start", startStr);
                    raw.put("end", bucket.path("end").asText(""));
                    raw.put("tweetCount", count);

                    points.add(TrendDataPoint.builder()
                            .keyword(keyword)
                            .source(getSourceName())
                            .metricType(getMetricType())
                            .value(BigDecimal.valueOf(count))
                            .confidence(BigDecimal.valueOf(getDefaultConfidence()))
                            .dataDate(date)
                            .rawData(raw)
                            .build());
                }
            }
            return points;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Twitter/X 抓取失败: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean healthCheck() {
        return healthCheck(Map.of());
    }

    @Override
    public boolean healthCheck(Map<String, Object> config) {
        String bearer = getString(config, "bearer_token", "bearer-token", "");
        if (bearer.isBlank()) return false;
        String baseUrl = trimTrailingSlash(getString(config, "base_url", "base-url", DEFAULT_BASE_URL));
        try {
            CrawlerHttpClient.HttpResult resp = httpClient.get(
                    baseUrl + "/tweets/counts/recent?query=ai&granularity=day",
                    Map.of("Authorization", "Bearer " + bearer));
            return resp.isSuccessful() && objectMapper.readTree(resp.body()).has("data");
        } catch (Exception e) {
            log.warn("[Twitter] 健康检查失败: {}", e.getMessage());
            return false;
        }
    }

    private String getString(Map<String, Object> config, String key1, String key2, String fallback) {
        if (config == null) return fallback;
        Object v = config.getOrDefault(key1, config.get(key2));
        if (v == null || String.valueOf(v).isBlank()) return fallback;
        return String.valueOf(v).trim();
    }

    private String trimTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
