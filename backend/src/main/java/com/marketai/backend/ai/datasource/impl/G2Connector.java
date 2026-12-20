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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * G2 评测真实 API 连接器
 *
 * 对接端点: GET https://data.g2.com/api/v1/products?filter[name]={keyword}
 * 认证方式: Authorization: Token token={api_key}
 * 指标语义: review_count (关键词关联 B2B SaaS 产品的累计评测数, rawData 记录各产品星级与链接)
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class G2Connector implements DataSourceConnector {

    private static final String DEFAULT_BASE_URL = "https://data.g2.com/api/v1";

    private final CrawlerHttpClient httpClient;
    private final ObjectMapper objectMapper;

    @Override public String getSourceName() { return "g2"; }
    @Override public String getDisplayName() { return "G2 评测"; }
    @Override public String getCategory() { return "review"; }
    @Override public String getMetricType() { return "review_count"; }
    @Override public String getCrawlMode() { return "api_key"; }
    @Override public double getDefaultConfidence() { return 0.95; }

    @Override
    public String getDescription() {
        return "对接 G2 Data API 采集 B2B SaaS 产品评论数与星级评分，需配置 G2 企业 api_key";
    }

    @Override
    public List<String> getConfigFields() {
        return List.of("base_url", "api_key");
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate) {
        return fetch(keyword, startDate, endDate, Map.of());
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate, Map<String, Object> config) {
        String apiKey = getString(config, "api_key", "api-key", "");
        if (apiKey.isBlank()) {
            throw new IllegalStateException("G2 评测需要先在数据源配置中填写有效的 api_key");
        }
        String baseUrl = trimTrailingSlash(getString(config, "base_url", "base-url", DEFAULT_BASE_URL));
        String url = baseUrl + "/products?filter[name]=" + CrawlerHttpClient.urlEncode(keyword) + "&page[size]=10";

        try {
            CrawlerHttpClient.HttpResult resp = httpClient.get(url, Map.of(
                    "Authorization", "Token token=" + apiKey,
                    "Accept", "application/vnd.api+json"
            ));
            if (resp.statusCode() == 401 || resp.statusCode() == 403) {
                throw new IllegalStateException("G2 api_key 无效或无访问权限 (HTTP " + resp.statusCode() + ")");
            }
            if (!resp.isSuccessful()) {
                throw new IllegalStateException("G2 Data API HTTP " + resp.statusCode());
            }

            JsonNode data = objectMapper.readTree(resp.body()).path("data");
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
                    .keyword(keyword)
                    .source(getSourceName())
                    .metricType(getMetricType())
                    .value(BigDecimal.valueOf(totalReviews))
                    .confidence(BigDecimal.valueOf(getDefaultConfidence()))
                    .dataDate(endDate)
                    .rawData(raw)
                    .build());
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
        if (apiKey.isBlank()) return false;
        String baseUrl = trimTrailingSlash(getString(config, "base_url", "base-url", DEFAULT_BASE_URL));
        try {
            CrawlerHttpClient.HttpResult resp = httpClient.get(
                    baseUrl + "/products?page[size]=1",
                    Map.of("Authorization", "Token token=" + apiKey, "Accept", "application/vnd.api+json"));
            return resp.isSuccessful() && objectMapper.readTree(resp.body()).has("data");
        } catch (Exception e) {
            log.warn("[G2] 健康检查失败: {}", e.getMessage());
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
