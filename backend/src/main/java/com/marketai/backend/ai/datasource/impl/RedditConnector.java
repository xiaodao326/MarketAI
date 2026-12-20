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
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reddit 真实爬虫连接器
 *
 * 采集策略:
 *   - 若配置了 client_id + client_secret: 自动通过 OAuth2 client_credentials 换取令牌, 调用 oauth.reddit.com/search
 *   - 未配置凭证时: 调用公开 JSON 搜索端点 www.reddit.com/search.json
 *   - 按帖子创建时间 (created_utc) 归档到每日桶, 以「帖子数 * 10 + 点赞数 + 评论数」衡量每日社媒讨论热度
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RedditConnector implements DataSourceConnector {

    private static final String DEFAULT_PUBLIC_URL = "https://www.reddit.com";
    private static final String DEFAULT_OAUTH_URL = "https://oauth.reddit.com";
    private static final String REDDIT_USER_AGENT = "MarketAI-TrendCrawler/1.0 (Market Demand Research)";

    private final CrawlerHttpClient httpClient;
    private final ObjectMapper objectMapper;

    @Override public String getSourceName() { return "reddit"; }
    @Override public String getDisplayName() { return "Reddit"; }
    @Override public String getCategory() { return "social"; }
    @Override public String getMetricType() { return "social_mentions"; }
    @Override public String getCrawlMode() { return "hybrid"; }
    @Override public double getDefaultConfidence() { return 0.85; }

    @Override
    public String getDescription() {
        return "抓取 Reddit 全站讨论帖与互动热度；默认使用公开 JSON 接口，配置 OAuth2 凭证后可享更高配额";
    }

    @Override
    public List<String> getConfigFields() {
        return List.of("base_url", "client_id", "client_secret", "subreddit");
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate) {
        return fetch(keyword, startDate, endDate, Map.of());
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate, Map<String, Object> config) {
        String clientId = getString(config, "client_id", "client-id", "");
        String clientSecret = getString(config, "client_secret", "client-secret", "");
        String subreddit = getString(config, "subreddit", "subreddit", "");

        String mode = "reddit_public";
        String body;

        try {
            if (!clientId.isBlank() && !clientSecret.isBlank()) {
                String oauthBase = trimTrailingSlash(getString(config, "base_url", "base-url", DEFAULT_OAUTH_URL));
                String authBase = trimTrailingSlash(getString(config, "auth_url", "auth-url", DEFAULT_PUBLIC_URL));
                String accessToken = requestOAuthToken(authBase, clientId, clientSecret);
                String prefix = subreddit.isBlank() ? "" : "/r/" + CrawlerHttpClient.urlEncode(subreddit);
                String url = oauthBase + prefix + "/search?q=" + CrawlerHttpClient.urlEncode(keyword)
                        + "&sort=new&t=month&limit=100&raw_json=1"
                        + (subreddit.isBlank() ? "" : "&restrict_sr=1");
                CrawlerHttpClient.HttpResult resp = httpClient.get(url, Map.of(
                        "Authorization", "Bearer " + accessToken,
                        "User-Agent", REDDIT_USER_AGENT
                ));
                if (!resp.isSuccessful()) {
                    throw new IllegalStateException("Reddit OAuth API HTTP " + resp.statusCode());
                }
                body = resp.body();
                mode = "reddit_oauth";
            } else {
                String publicBase = trimTrailingSlash(getString(config, "public_url", "base_url", DEFAULT_PUBLIC_URL));
                // 若默认 yml 配的是 oauth.reddit.com 而未配密钥, 自动回退公开域名
                if (publicBase.contains("oauth.reddit.com")) {
                    publicBase = DEFAULT_PUBLIC_URL;
                }
                String prefix = subreddit.isBlank() ? "" : "/r/" + CrawlerHttpClient.urlEncode(subreddit);
                String url = publicBase + prefix + "/search.json?q=" + CrawlerHttpClient.urlEncode(keyword)
                        + "&sort=new&t=month&limit=100&raw_json=1"
                        + (subreddit.isBlank() ? "" : "&restrict_sr=1");
                CrawlerHttpClient.HttpResult resp = httpClient.get(url, Map.of("User-Agent", REDDIT_USER_AGENT));
                if (!resp.isSuccessful()) {
                    throw new IllegalStateException("Reddit 公开接口 HTTP " + resp.statusCode());
                }
                body = resp.body();
            }

            return parseListingToPoints(keyword, startDate, endDate, body, mode);
        } catch (Exception e) {
            throw new IllegalStateException("Reddit 抓取失败: " + e.getMessage(), e);
        }
    }

    private String requestOAuthToken(String authBase, String clientId, String clientSecret) throws Exception {
        String basic = Base64.getEncoder().encodeToString((clientId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));
        CrawlerHttpClient.HttpResult resp = httpClient.postForm(
                authBase + "/api/v1/access_token",
                Map.of("Authorization", "Basic " + basic, "User-Agent", REDDIT_USER_AGENT),
                Map.of("grant_type", "client_credentials")
        );
        if (!resp.isSuccessful()) {
            throw new IllegalStateException("Reddit OAuth 认证失败 HTTP " + resp.statusCode());
        }
        String token = objectMapper.readTree(resp.body()).path("access_token").asText("");
        if (token.isBlank()) {
            throw new IllegalStateException("Reddit OAuth 响应缺少 access_token");
        }
        return token;
    }

    private List<TrendDataPoint> parseListingToPoints(String keyword, LocalDate startDate, LocalDate endDate,
                                                      String jsonBody, String mode) throws Exception {
        JsonNode children = objectMapper.readTree(jsonBody).path("data").path("children");

        Map<LocalDate, Long> dailyHeat = new TreeMap<>();
        Map<LocalDate, Integer> dailyPostCount = new TreeMap<>();
        LocalDate cur = startDate;
        while (!cur.isAfter(endDate)) {
            dailyHeat.put(cur, 0L);
            dailyPostCount.put(cur, 0);
            cur = cur.plusDays(1);
        }

        List<Map<String, Object>> topPosts = new ArrayList<>();
        if (children.isArray()) {
            for (JsonNode child : children) {
                JsonNode data = child.path("data");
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
                    Map<String, Object> post = new LinkedHashMap<>();
                    post.put("title", data.path("title").asText(""));
                    post.put("subreddit", data.path("subreddit_name_prefixed").asText(""));
                    post.put("score", score);
                    post.put("comments", comments);
                    post.put("date", postDate.toString());
                    topPosts.add(post);
                }
            }
        }

        double confidence = "reddit_oauth".equals(mode) ? 0.92 : getDefaultConfidence();
        List<TrendDataPoint> points = new ArrayList<>();
        for (Map.Entry<LocalDate, Long> entry : dailyHeat.entrySet()) {
            LocalDate date = entry.getKey();
            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("mode", mode);
            raw.put("postCount", dailyPostCount.getOrDefault(date, 0));
            if (date.equals(endDate)) {
                raw.put("topPosts", topPosts);
            }
            points.add(TrendDataPoint.builder()
                    .keyword(keyword)
                    .source(getSourceName())
                    .metricType(getMetricType())
                    .value(BigDecimal.valueOf(entry.getValue()))
                    .confidence(BigDecimal.valueOf(confidence))
                    .dataDate(date)
                    .rawData(raw)
                    .build());
        }

        log.info("[Reddit] 抓取完成: keyword={}, mode={}, totalMatched={}, points={}",
                keyword, mode, topPosts.size(), points.size());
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
                String authBase = trimTrailingSlash(getString(config, "auth_url", "auth-url", DEFAULT_PUBLIC_URL));
                return !requestOAuthToken(authBase, clientId, clientSecret).isBlank();
            }
            String publicBase = trimTrailingSlash(getString(config, "public_url", "base_url", DEFAULT_PUBLIC_URL));
            if (publicBase.contains("oauth.reddit.com")) publicBase = DEFAULT_PUBLIC_URL;
            CrawlerHttpClient.HttpResult resp = httpClient.get(
                    publicBase + "/search.json?q=technology&limit=1",
                    Map.of("User-Agent", REDDIT_USER_AGENT));
            return resp.isSuccessful() && objectMapper.readTree(resp.body()).has("data");
        } catch (Exception e) {
            log.warn("[Reddit] 健康检查失败: {}", e.getMessage());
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
