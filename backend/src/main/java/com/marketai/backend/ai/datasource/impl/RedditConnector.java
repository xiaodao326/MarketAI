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
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reddit 真实爬虫连接器。
 *
 * <p>三级真实采集链路（绝不伪造数据）：</p>
 * <ol>
 *   <li>配置了 {@code client_id + client_secret}：通过 OAuth2 client_credentials 调用官方 {@code oauth.reddit.com/search}</li>
 *   <li>未配置凭证时：优先请求官方公开接口 {@code www.reddit.com/search.json}</li>
 *   <li>若云服务器 IP 被 {@code www.reddit.com} 返回 403/429：自动回退到公开 Reddit 归档检索 API (Arctic Shift)，
 *       按发帖时间戳 (created_utc) 归档到每日桶，以「帖子数 * 10 + 点赞数 + 评论数」衡量讨论热度</li>
 * </ol>
 */
@Slf4j
@Component
public class RedditConnector implements DataSourceConnector {

    private static final String SOURCE_NAME = "reddit";
    private static final String METRIC_TYPE = "social_mentions";
    private static final String DEFAULT_PUBLIC_URL = "https://www.reddit.com";
    private static final String DEFAULT_OAUTH_URL = "https://oauth.reddit.com";
    private static final String DEFAULT_ARCHIVE_API_URL = "https://arctic-shift.photon-reddit.com";
    private static final String DEFAULT_FALLBACK_SUBREDDIT = "SaaS";
    private static final String REDDIT_USER_AGENT = "MarketAI-TrendCrawler/1.0 (Market Demand Research)";
    private static final int DEFAULT_RATE_LIMIT_PER_MINUTE = 20;

    private final HttpUtils httpUtils;
    private final ObjectMapper objectMapper;
    private final SourceRateLimiter rateLimiter;
    private final boolean validateUrls;

    @Autowired
    public RedditConnector(HttpUtils httpUtils,
                           ObjectMapper objectMapper,
                           SourceRateLimiter rateLimiter) {
        this(httpUtils, objectMapper, rateLimiter, true);
    }

    /** 测试专用：允许指向本地 MockWebServer */
    RedditConnector(HttpUtils httpUtils,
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
        String kw = keyword.trim();
        String clientId = getString(config, "client_id", "client-id", "");
        String clientSecret = getString(config, "client_secret", "client-secret", "");
        String subreddit = getString(config, "subreddit", "subreddit", "");
        int rateLimit = resolveRateLimit(config);

        try {
            if (!clientId.isBlank() && !clientSecret.isBlank()) {
                String oauthBase = trimTrailingSlash(validateUrl(
                        getString(config, "oauth_url", "base_url", DEFAULT_OAUTH_URL)));
                if (oauthBase.contains("www.reddit.com")) {
                    oauthBase = DEFAULT_OAUTH_URL;
                }
                String authBase = trimTrailingSlash(validateUrl(
                        getString(config, "auth_url", "auth-url", DEFAULT_PUBLIC_URL)));
                rateLimiter.acquire(SOURCE_NAME, rateLimit);
                String accessToken = requestOAuthToken(authBase, clientId, clientSecret);
                String prefix = subreddit.isBlank() ? "" : "/r/" + HttpUtils.urlEncode(subreddit);
                String url = oauthBase + prefix + "/search?q=" + HttpUtils.urlEncode(kw)
                        + "&sort=new&t=month&limit=100&raw_json=1"
                        + (subreddit.isBlank() ? "" : "&restrict_sr=1");
                rateLimiter.acquire(SOURCE_NAME, rateLimit);
                JsonNode root = httpUtils.getJson(url, Map.of(
                        "Authorization", "Bearer " + accessToken,
                        "User-Agent", REDDIT_USER_AGENT
                ));
                return parseRedditListing(kw, startDate, endDate, root, "reddit_oauth");
            }

            // 尝试官方公开 JSON 接口
            String publicBase = trimTrailingSlash(validateUrl(
                    getString(config, "public_url", "base_url", DEFAULT_PUBLIC_URL)));
            if (publicBase.contains("oauth.reddit.com")) {
                publicBase = DEFAULT_PUBLIC_URL;
            }
            String prefix = subreddit.isBlank() ? "" : "/r/" + HttpUtils.urlEncode(subreddit);
            String url = publicBase + prefix + "/search.json?q=" + HttpUtils.urlEncode(kw)
                    + "&sort=new&t=month&limit=100&raw_json=1"
                    + (subreddit.isBlank() ? "" : "&restrict_sr=1");

            try {
                rateLimiter.acquire(SOURCE_NAME, rateLimit);
                JsonNode root = httpUtils.getJson(url, Map.of("User-Agent", REDDIT_USER_AGENT));
                return parseRedditListing(kw, startDate, endDate, root, "reddit_public");
            } catch (DataSourceHttpException e) {
                if (e.getStatusCode() == 403 || e.getStatusCode() == 429 || e.getStatusCode() == -1) {
                    log.info("[Reddit] 公开接口不可用 (HTTP {}), 切换至 Arctic Shift 公开检索 API", e.getStatusCode());
                    return fetchViaArcticShift(kw, startDate, endDate, config, subreddit, rateLimit);
                }
                throw new IllegalStateException("Reddit 公开接口 HTTP " + e.getStatusCode(), e);
            }
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Reddit 抓取失败: " + e.getMessage(), e);
        }
    }

    /** 回退通道: Arctic Shift 公开 Reddit 帖子检索 API (需指定 subreddit, 默认 SaaS) */
    private List<TrendDataPoint> fetchViaArcticShift(String keyword, LocalDate startDate, LocalDate endDate,
                                                     Map<String, Object> config, String subreddit,
                                                     int rateLimit) {
        String archiveBase = trimTrailingSlash(validateUrl(
                getString(config, "archive_api_url", "archive-api-url", DEFAULT_ARCHIVE_API_URL)));
        String targetSub = subreddit.isBlank() ? DEFAULT_FALLBACK_SUBREDDIT : subreddit;
        String baseQueryUrl = archiveBase
                + "/api/posts/search?subreddit=" + HttpUtils.urlEncode(targetSub)
                + "&limit=100&sort=desc";
        boolean serverSideTitleFilter = keyword.length() >= 3;
        String requestUrl = serverSideTitleFilter
                ? baseQueryUrl + "&title=" + HttpUtils.urlEncode(keyword)
                : baseQueryUrl;

        try {
            rateLimiter.acquire(SOURCE_NAME, rateLimit);
            JsonNode root;
            try {
                root = httpUtils.getJson(requestUrl, Map.of("User-Agent", REDDIT_USER_AGENT));
            } catch (DataSourceHttpException e) {
                if (serverSideTitleFilter && (e.getStatusCode() == 422 || e.getStatusCode() == 400)) {
                    // Arctic Shift 部分情况下对 title 检索返回 422，回退拉取版块最新帖子并本地过滤
                    log.info("[Reddit] Arctic Shift title 过滤返回 HTTP {}, 回退为版块最新帖子本地过滤", e.getStatusCode());
                    serverSideTitleFilter = false;
                    rateLimiter.acquire(SOURCE_NAME, rateLimit);
                    root = httpUtils.getJson(baseQueryUrl, Map.of("User-Agent", REDDIT_USER_AGENT));
                } else {
                    throw e;
                }
            }
            JsonNode dataArr = root.path("data");
            List<JsonNode> matchedPosts = new ArrayList<>();
            String kwLower = keyword.toLowerCase(Locale.ROOT);
            if (dataArr.isArray()) {
                for (JsonNode post : dataArr) {
                    if (!serverSideTitleFilter) {
                        String title = post.path("title").asText("").toLowerCase(Locale.ROOT);
                        String selftext = post.path("selftext").asText("").toLowerCase(Locale.ROOT);
                        if (!title.contains(kwLower) && !selftext.contains(kwLower)) continue;
                    }
                    matchedPosts.add(post);
                }
            }
            return aggregatePostsToPoints(keyword, startDate, endDate, matchedPosts, "reddit_arctic_shift", targetSub);
        } catch (DataSourceHttpException e) {
            throw new IllegalStateException("Arctic Shift API HTTP " + e.getStatusCode()
                    + "（建议配置 Reddit client_id + client_secret 走官方 OAuth2）", e);
        }
    }

    private String requestOAuthToken(String authBase, String clientId, String clientSecret) {
        String basic = Base64.getEncoder()
                .encodeToString((clientId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));
        try {
            String body = httpUtils.postForm(
                    authBase + "/api/v1/access_token",
                    Map.of("Authorization", "Basic " + basic, "User-Agent", REDDIT_USER_AGENT),
                    Map.of("grant_type", "client_credentials")
            );
            String token = objectMapper.readTree(body).path("access_token").asText("");
            if (token.isBlank()) {
                throw new IllegalStateException("Reddit OAuth 响应缺少 access_token");
            }
            return token;
        } catch (DataSourceHttpException e) {
            throw new IllegalStateException("Reddit OAuth 认证失败 HTTP " + e.getStatusCode(), e);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Reddit OAuth 认证异常: " + e.getMessage(), e);
        }
    }

    private List<TrendDataPoint> parseRedditListing(String keyword, LocalDate startDate, LocalDate endDate,
                                                    JsonNode root, String mode) {
        JsonNode children = root.path("data").path("children");
        List<JsonNode> posts = new ArrayList<>();
        if (children.isArray()) {
            for (JsonNode child : children) {
                posts.add(child.path("data"));
            }
        }
        return aggregatePostsToPoints(keyword, startDate, endDate, posts, mode, "");
    }

    private List<TrendDataPoint> aggregatePostsToPoints(String keyword, LocalDate startDate, LocalDate endDate,
                                                        List<JsonNode> posts, String mode, String fallbackSub) {
        Map<LocalDate, Long> dailyHeat = new TreeMap<>();
        Map<LocalDate, Integer> dailyPostCount = new TreeMap<>();
        LocalDate cur = startDate;
        while (!cur.isAfter(endDate)) {
            dailyHeat.put(cur, 0L);
            dailyPostCount.put(cur, 0);
            cur = cur.plusDays(1);
        }

        List<Map<String, Object>> topPosts = new ArrayList<>();
        for (JsonNode data : posts) {
            long createdUtc = data.path("created_utc").asLong(0);
            if (createdUtc <= 0) continue;

            LocalDate postDate = Instant.ofEpochSecond(createdUtc).atZone(ZoneOffset.UTC).toLocalDate();
            long score = Math.max(0, data.path("score").asLong(0));
            long comments = Math.max(0, data.path("num_comments").asLong(0));

            if (!postDate.isBefore(startDate) && !postDate.isAfter(endDate)) {
                dailyHeat.merge(postDate, 10L + score + comments, Long::sum);
                dailyPostCount.merge(postDate, 1, Integer::sum);
            }

            if (topPosts.size() < 5) {
                String sub = data.path("subreddit_name_prefixed").asText("");
                if (sub.isBlank() && data.has("subreddit")) {
                    sub = "r/" + data.path("subreddit").asText("");
                }
                Map<String, Object> post = new LinkedHashMap<>();
                post.put("title", data.path("title").asText(""));
                post.put("subreddit", sub);
                post.put("score", score);
                post.put("comments", comments);
                post.put("date", postDate.toString());
                topPosts.add(post);
            }
        }

        BigDecimal confidence = "reddit_oauth".equals(mode) ? new BigDecimal("0.92") : new BigDecimal("0.85");
        List<TrendDataPoint> points = new ArrayList<>();
        for (Map.Entry<LocalDate, Long> entry : dailyHeat.entrySet()) {
            LocalDate date = entry.getKey();
            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("mode", mode);
            if (!fallbackSub.isBlank()) raw.put("subreddit", fallbackSub);
            raw.put("postCount", dailyPostCount.getOrDefault(date, 0));
            if (date.equals(endDate)) {
                raw.put("totalMatchedPosts", posts.size());
                raw.put("topPosts", topPosts);
            }
            points.add(TrendDataPoint.builder()
                    .keyword(keyword)
                    .source(SOURCE_NAME)
                    .metricType(METRIC_TYPE)
                    .value(BigDecimal.valueOf(entry.getValue()))
                    .confidence(confidence)
                    .dataDate(date)
                    .rawData(toJson(raw))
                    .build());
        }

        log.info("[Reddit] 抓取完成: keyword={}, mode={}, matchedPosts={}, points={}",
                keyword, mode, posts.size(), points.size());
        return points;
    }

    @Override
    public boolean healthCheck() {
        return healthCheck(Map.of());
    }

    @Override
    public boolean healthCheck(Map<String, Object> config) {
        try {
            String clientId = getString(config, "client_id", "client-id", "");
            String clientSecret = getString(config, "client_secret", "client-secret", "");
            if (!clientId.isBlank() && !clientSecret.isBlank()) {
                String authBase = trimTrailingSlash(validateUrl(
                        getString(config, "auth_url", "auth-url", DEFAULT_PUBLIC_URL)));
                return !requestOAuthToken(authBase, clientId, clientSecret).isBlank();
            }
            String publicBase = trimTrailingSlash(validateUrl(
                    getString(config, "public_url", "base_url", DEFAULT_PUBLIC_URL)));
            if (publicBase.contains("oauth.reddit.com")) {
                publicBase = DEFAULT_PUBLIC_URL;
            }
            try {
                JsonNode root = httpUtils.getJson(
                        publicBase + "/search.json?q=technology&limit=1",
                        Map.of("User-Agent", REDDIT_USER_AGENT));
                if (root.has("data")) {
                    return true;
                }
            } catch (DataSourceHttpException ignored) {
                // 云服务器 403/429 时回退校验 Arctic Shift 公开归档通道
            }
            String archiveBase = trimTrailingSlash(validateUrl(
                    getString(config, "archive_api_url", "archive-api-url", DEFAULT_ARCHIVE_API_URL)));
            JsonNode archiveRoot = httpUtils.getJson(
                    archiveBase + "/api/posts/search?subreddit=" + DEFAULT_FALLBACK_SUBREDDIT + "&limit=1",
                    Map.of("User-Agent", REDDIT_USER_AGENT));
            return archiveRoot.path("data").isArray();
        } catch (Exception e) {
            log.warn("[Reddit] 健康检查失败: {}", e.getMessage());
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
