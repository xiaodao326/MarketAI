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
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Twitter / X API v2 真实连接器。
 *
 * <p>对接端点：{@code GET /2/tweets/counts/recent?query={keyword}&granularity=day}，
 * 认证方式为 Bearer Token（优先读取 {@code bearer_token}，兼容 {@code api_key}）。
 * 未配置凭证时明确报错，不伪造数据。</p>
 */
@Slf4j
@Component
public class TwitterConnector implements DataSourceConnector {

    private static final String SOURCE_NAME = "twitter";
    private static final String METRIC_TYPE = "social_mentions";
    private static final String DEFAULT_BASE_URL = "https://api.twitter.com/2";
    private static final BigDecimal CONFIDENCE = new BigDecimal("0.95");
    private static final int DEFAULT_RATE_LIMIT_PER_MINUTE = 30;

    private final HttpUtils httpUtils;
    private final ObjectMapper objectMapper;
    private final SourceRateLimiter rateLimiter;
    private final boolean validateUrls;

    @Autowired
    public TwitterConnector(HttpUtils httpUtils,
                            ObjectMapper objectMapper,
                            SourceRateLimiter rateLimiter) {
        this(httpUtils, objectMapper, rateLimiter, true);
    }

    /** 测试专用：允许指向本地 MockWebServer */
    TwitterConnector(HttpUtils httpUtils,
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
        String bearer = resolveBearerToken(config);
        if (bearer.isBlank()) {
            throw new IllegalStateException("Twitter/X 需要先在数据源配置中填写有效的 bearer_token 或 api_key");
        }

        String baseUrl = trimTrailingSlash(validateUrl(
                getString(config, "base_url", "base-url", DEFAULT_BASE_URL)));
        LocalDate effectiveStart = startDate.isBefore(LocalDate.now().minusDays(6))
                ? LocalDate.now().minusDays(6)
                : startDate;
        String startIso = effectiveStart.atStartOfDay().atOffset(ZoneOffset.UTC)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        String url = baseUrl + "/tweets/counts/recent?query=" + HttpUtils.urlEncode(keyword.trim())
                + "&granularity=day&start_time=" + HttpUtils.urlEncode(startIso);

        try {
            rateLimiter.acquire(SOURCE_NAME, resolveRateLimit(config));
            JsonNode root = httpUtils.getJson(url, Map.of("Authorization", "Bearer " + bearer));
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
                            .keyword(keyword.trim())
                            .source(SOURCE_NAME)
                            .metricType(METRIC_TYPE)
                            .value(BigDecimal.valueOf(count))
                            .confidence(CONFIDENCE)
                            .dataDate(date)
                            .rawData(toJson(raw))
                            .build());
                }
            }
            return points;
        } catch (DataSourceHttpException e) {
            if (e.getStatusCode() == 401 || e.getStatusCode() == 403) {
                throw new IllegalStateException("Twitter/X Bearer Token 无效或无 API v2 权限 (HTTP " + e.getStatusCode() + ")", e);
            }
            throw new IllegalStateException("Twitter/X API HTTP " + e.getStatusCode(), e);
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
        String bearer = resolveBearerToken(config);
        if (bearer.isBlank()) {
            return false;
        }
        try {
            String baseUrl = trimTrailingSlash(validateUrl(
                    getString(config, "base_url", "base-url", DEFAULT_BASE_URL)));
            JsonNode root = httpUtils.getJson(
                    baseUrl + "/tweets/counts/recent?query=ai&granularity=day",
                    Map.of("Authorization", "Bearer " + bearer));
            return root.has("data");
        } catch (Exception e) {
            log.warn("[Twitter] 健康检查失败: {}", e.getMessage());
            return false;
        }
    }

    private String resolveBearerToken(Map<String, Object> config) {
        String bearer = getString(config, "bearer_token", "bearer-token", "");
        if (!bearer.isBlank()) {
            return bearer;
        }
        return getString(config, "api_key", "api-key", "");
    }

    private String validateUrl(String url) {
        return validateUrls ? ConnectorUrlValidator.requireSafeUrl(SOURCE_NAME, url) : url;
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

    private String trimTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}
