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
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * App Store 真实爬虫连接器
 *
 * 采集策略 (无需 API Key):
 *   1. 调用 Apple iTunes Search API 检索关键词相关 App, 获取总评分数与平均评分
 *   2. 对排名靠前的 Top 3 App 抓取 iTunes RSS Customer Reviews JSON, 按评论发布日期聚合每日新增评论量
 *   3. 将代表性 App 列表与最新评论样本写入 rawData, 供前端试抓预览与 AI 洞察溯源
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AppStoreConnector implements DataSourceConnector {

    private static final String DEFAULT_BASE_URL = "https://itunes.apple.com";
    private static final String DEFAULT_COUNTRY = "cn";
    private static final int MAX_APPS_FOR_REVIEWS = 3;

    private final CrawlerHttpClient httpClient;
    private final ObjectMapper objectMapper;

    @Override public String getSourceName() { return "app_store"; }
    @Override public String getDisplayName() { return "App Store"; }
    @Override public String getCategory() { return "review"; }
    @Override public String getMetricType() { return "review_count"; }
    @Override public String getCrawlMode() { return "live"; }
    @Override public double getDefaultConfidence() { return 0.90; }

    @Override
    public String getDescription() {
        return "通过 Apple iTunes Search API 与 RSS 评论流实时抓取相关应用评分与每日评论数，无需 API Key";
    }

    @Override
    public List<String> getConfigFields() {
        return List.of("base_url", "country");
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate) {
        return fetch(keyword, startDate, endDate, Map.of());
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate, Map<String, Object> config) {
        String baseUrl = trimTrailingSlash(getString(config, "base_url", "base-url", DEFAULT_BASE_URL));
        String country = getString(config, "country", "country", DEFAULT_COUNTRY);

        String searchUrl = baseUrl + "/search?term=" + CrawlerHttpClient.urlEncode(keyword)
                + "&entity=software&country=" + CrawlerHttpClient.urlEncode(country) + "&limit=10";

        try {
            CrawlerHttpClient.HttpResult resp = httpClient.get(searchUrl);
            if (!resp.isSuccessful()) {
                throw new IllegalStateException("iTunes Search API HTTP " + resp.statusCode());
            }

            JsonNode root = objectMapper.readTree(resp.body());
            JsonNode results = root.path("results");

            List<Map<String, Object>> topApps = new ArrayList<>();
            List<Long> topAppIds = new ArrayList<>();
            long totalRatings = 0;
            double ratingWeightedSum = 0;

            if (results.isArray()) {
                for (JsonNode app : results) {
                    long trackId = app.path("trackId").asLong(0);
                    String name = app.path("trackName").asText("");
                    long ratingCount = app.path("userRatingCount").asLong(0);
                    double avgRating = app.path("averageUserRating").asDouble(0.0);
                    if (trackId <= 0 || name.isBlank()) continue;

                    totalRatings += ratingCount;
                    ratingWeightedSum += avgRating * Math.max(1, ratingCount);

                    if (topApps.size() < 5) {
                        Map<String, Object> appInfo = new LinkedHashMap<>();
                        appInfo.put("trackId", trackId);
                        appInfo.put("name", name);
                        appInfo.put("seller", app.path("sellerName").asText(""));
                        appInfo.put("rating", BigDecimal.valueOf(avgRating).setScale(2, RoundingMode.HALF_UP));
                        appInfo.put("ratingCount", ratingCount);
                        topApps.add(appInfo);
                    }
                    if (topAppIds.size() < MAX_APPS_FOR_REVIEWS) {
                        topAppIds.add(trackId);
                    }
                }
            }

            // 按日期统计近期真实评论条数
            Map<LocalDate, Integer> dailyReviews = new TreeMap<>();
            LocalDate cur = startDate;
            while (!cur.isAfter(endDate)) {
                dailyReviews.put(cur, 0);
                cur = cur.plusDays(1);
            }

            List<Map<String, Object>> sampleReviews = new ArrayList<>();
            for (Long appId : topAppIds) {
                fetchAppReviews(baseUrl, country, appId, startDate, endDate, dailyReviews, sampleReviews);
            }

            double avgRatingOverall = totalRatings > 0
                    ? BigDecimal.valueOf(ratingWeightedSum / totalRatings).setScale(2, RoundingMode.HALF_UP).doubleValue()
                    : 0.0;

            int totalRssReviews = dailyReviews.values().stream().mapToInt(Integer::intValue).sum();
            boolean useCumulativeFallback = totalRssReviews == 0 && totalRatings > 0;

            List<TrendDataPoint> points = new ArrayList<>();
            for (Map.Entry<LocalDate, Integer> entry : dailyReviews.entrySet()) {
                LocalDate date = entry.getKey();
                int dayReviewCount = entry.getValue();
                // Apple 部分应用已下线旧版 RSS 评论流 (返回空列表); 此时在当日记录 iTunes 官方真实累计评分数
                long metricVal = (useCumulativeFallback && date.equals(endDate)) ? totalRatings : dayReviewCount;

                Map<String, Object> raw = new LinkedHashMap<>();
                raw.put("mode", "itunes_live");
                raw.put("metricBasis", useCumulativeFallback ? "itunes_cumulative_ratings" : "rss_daily_reviews");
                raw.put("country", country);
                raw.put("matchedAppsCount", results.isArray() ? results.size() : 0);
                raw.put("totalCumulativeRatings", totalRatings);
                raw.put("avgRating", avgRatingOverall);
                if (date.equals(endDate)) {
                    raw.put("topApps", topApps);
                    raw.put("sampleReviews", sampleReviews);
                }

                if (useCumulativeFallback && !date.equals(endDate)) {
                    // 无按日 RSS 评论时, 仅保留当日真实快照, 不伪造历史日期数据
                    continue;
                }

                points.add(TrendDataPoint.builder()
                        .keyword(keyword)
                        .source(getSourceName())
                        .metricType(getMetricType())
                        .value(BigDecimal.valueOf(metricVal))
                        .confidence(BigDecimal.valueOf(getDefaultConfidence()))
                        .dataDate(date)
                        .rawData(raw)
                        .build());
            }

            log.info("[AppStore] 抓取完成: keyword={}, matchedApps={}, points={}",
                    keyword, topApps.size(), points.size());
            return points;
        } catch (Exception e) {
            throw new IllegalStateException("App Store 抓取失败: " + e.getMessage(), e);
        }
    }

    private void fetchAppReviews(String baseUrl, String country, Long appId,
                                 LocalDate startDate, LocalDate endDate,
                                 Map<LocalDate, Integer> dailyReviews,
                                 List<Map<String, Object>> sampleReviews) {
        String rssUrl = baseUrl + "/" + CrawlerHttpClient.urlEncode(country)
                + "/rss/customerreviews/id=" + appId + "/sortBy=mostRecent/json";
        try {
            CrawlerHttpClient.HttpResult resp = httpClient.get(rssUrl);
            if (!resp.isSuccessful()) return;

            JsonNode entries = objectMapper.readTree(resp.body()).path("feed").path("entry");
            if (!entries.isArray()) return;

            for (JsonNode entry : entries) {
                // iTunes RSS 第一条可能是 App 元数据而非评论, 仅统计含 im:rating 的评论项
                JsonNode ratingNode = entry.path("im:rating").path("label");
                if (ratingNode.isMissingNode()) continue;

                String updatedStr = entry.path("updated").path("label").asText("");
                LocalDate reviewDate = parseIsoDate(updatedStr);
                if (reviewDate != null && !reviewDate.isBefore(startDate) && !reviewDate.isAfter(endDate)) {
                    dailyReviews.merge(reviewDate, 1, Integer::sum);
                }

                if (sampleReviews.size() < 6) {
                    Map<String, Object> rev = new LinkedHashMap<>();
                    rev.put("appId", appId);
                    rev.put("rating", ratingNode.asInt(0));
                    rev.put("title", entry.path("title").path("label").asText(""));
                    rev.put("date", reviewDate != null ? reviewDate.toString() : updatedStr);
                    sampleReviews.add(rev);
                }
            }
        } catch (Exception e) {
            log.debug("[AppStore] 获取 App({}) RSS 评论失败, 跳过: {}", appId, e.getMessage());
        }
    }

    @Override
    public boolean healthCheck() {
        return healthCheck(Map.of());
    }

    @Override
    public boolean healthCheck(Map<String, Object> config) {
        String baseUrl = trimTrailingSlash(getString(config, "base_url", "base-url", DEFAULT_BASE_URL));
        try {
            CrawlerHttpClient.HttpResult resp = httpClient.get(baseUrl + "/search?term=ai&entity=software&limit=1");
            return resp.isSuccessful() && objectMapper.readTree(resp.body()).has("results");
        } catch (Exception e) {
            log.warn("[AppStore] 健康检查失败: {}", e.getMessage());
            return false;
        }
    }

    private LocalDate parseIsoDate(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return OffsetDateTime.parse(raw).toLocalDate();
        } catch (Exception e) {
            return raw.length() >= 10 ? LocalDate.parse(raw.substring(0, 10)) : null;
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
