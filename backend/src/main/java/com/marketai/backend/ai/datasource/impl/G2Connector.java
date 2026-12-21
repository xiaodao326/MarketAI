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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * G2 评测真实 API 连接器。
 *
 * <p>对接端点：{@code GET https://data.g2.com/api/v1/products?filter[name]={keyword}}，
 * 认证方式：{@code Authorization: Token token={api_key}}。</p>
 */
@Slf4j
@Component
public class G2Connector implements DataSourceConnector {

    private static final String SOURCE_NAME = "g2";
    private static final String METRIC_TYPE = "review_count";
    private static final String DEFAULT_BASE_URL = "https://data.g2.com/api/v1";
    private static final BigDecimal CONFIDENCE = new BigDecimal("0.95");
    private static final int DEFAULT_RATE_LIMIT_PER_MINUTE = 20;

    private final HttpUtils httpUtils;
    private final ObjectMapper objectMapper;
    private final SourceRateLimiter rateLimiter;
    private final boolean validateUrls;

    @Autowired
    public G2Connector(HttpUtils httpUtils,
                       ObjectMapper objectMapper,
                       SourceRateLimiter rateLimiter) {
        this(httpUtils, objectMapper, rateLimiter, true);
    }

    /** 测试专用：允许指向本地 MockWebServer */
    G2Connector(HttpUtils httpUtils,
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
        if (apiKey.isBlank()) {
            throw new IllegalStateException("G2 评测需要先在数据源配置中填写有效的 api_key");
        }
        String baseUrl = trimTrailingSlash(validateUrl(
                getString(config, "base_url", "base-url", DEFAULT_BASE_URL)));
        String url = baseUrl + "/products?filter[name]=" + HttpUtils.urlEncode(keyword.trim()) + "&page[size]=10";

        try {
            rateLimiter.acquire(SOURCE_NAME, resolveRateLimit(config));
            JsonNode root = httpUtils.getJson(url, Map.of(
                    "Authorization", "Token token=" + apiKey,
                    "Accept", "application/vnd.api+json"
            ));
            JsonNode data = root.path("data");
            long totalReviews = 0;
            List<Map<String, Object>> products = new ArrayList<>();

            if (data.isArray()) {
                for (JsonNode item : data) {
                    JsonNode attrs = item.path("attributes");
                    long reviewCount = attrs.path("review_count").asLong(0);
                    totalReviews += reviewCount;
                    if (products.size() < 5) {
                        Map<String, Object> p = new LinkedHashMap<>();
                        p.put("name", attrs.path("name").asText(""));
                        p.put("reviewCount", reviewCount);
                        p.put("starRating", attrs.path("star_rating").asDouble(0.0));
                        p.put("domain", attrs.path("domain").asText(""));
                        products.add(p);
                    }
                }
            }

            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("mode", "g2_api");
            raw.put("matchedProducts", products.size());
            raw.put("products", products);

            return List.of(TrendDataPoint.builder()
                    .keyword(keyword.trim())
                    .source(SOURCE_NAME)
                    .metricType(METRIC_TYPE)
                    .value(BigDecimal.valueOf(totalReviews))
                    .confidence(CONFIDENCE)
                    .dataDate(endDate)
                    .rawData(toJson(raw))
                    .build());
        } catch (DataSourceHttpException e) {
            if (e.getStatusCode() == 401 || e.getStatusCode() == 403) {
                throw new IllegalStateException("G2 api_key 无效或无访问权限 (HTTP " + e.getStatusCode() + ")", e);
            }
            throw new IllegalStateException("G2 Data API HTTP " + e.getStatusCode(), e);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("G2 评测抓取失败: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean healthCheck() {
        return healthCheck(Map.of());
    }

    @Override
    public boolean healthCheck(Map<String, Object> config) {
        String apiKey = getString(config, "api_key", "api-key", "");
        if (apiKey.isBlank()) {
            return false;
        }
        try {
            String baseUrl = trimTrailingSlash(validateUrl(
                    getString(config, "base_url", "base-url", DEFAULT_BASE_URL)));
            JsonNode root = httpUtils.getJson(
                    baseUrl + "/products?page[size]=1",
                    Map.of("Authorization", "Token token=" + apiKey, "Accept", "application/vnd.api+json"));
            return root.has("data");
        } catch (Exception e) {
            log.warn("[G2] 健康检查失败: {}", e.getMessage());
            return false;
        }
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
