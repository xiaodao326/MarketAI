package com.marketai.backend.ai.datasource.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.util.HttpUtils;
import com.marketai.backend.ai.datasource.util.SourceRateLimiter;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("移植连接器单元测试 (GoogleTrends / Reddit / Twitter / G2)")
class PortedConnectorsTest {

    private MockWebServer server;
    private HttpUtils httpUtils;
    private ObjectMapper objectMapper;
    private SourceRateLimiter rateLimiter;

    @BeforeEach
    void setUp() throws Exception {
        server = new MockWebServer();
        server.start();
        objectMapper = new ObjectMapper();
        httpUtils = new HttpUtils(objectMapper);
        rateLimiter = new SourceRateLimiter();
    }

    @AfterEach
    void tearDown() throws Exception {
        server.shutdown();
    }

    private String baseUrl() {
        String url = server.url("/").toString();
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    @Test
    @DisplayName("GoogleTrendsConnector: SerpAPI 模式与公开 RSS/Suggest 模式")
    void googleTrends_serpApiAndPublicMode() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        long ts = today.atStartOfDay().toEpochSecond(ZoneOffset.UTC);

        server.enqueue(new MockResponse().setBody("""
                {
                  "interest_over_time": {
                    "timeline_data": [
                      {
                        "timestamp": "%d",
                        "values": [{"extracted_value": 78}]
                      }
                    ]
                  }
                }
                """.formatted(ts)));

        GoogleTrendsConnector connector = new GoogleTrendsConnector(httpUtils, objectMapper, rateLimiter, false);
        List<TrendDataPoint> points = connector.fetch(
                "MarketAI", today, today,
                Map.of("api_key", "test-serp-key", "serpapi_url", baseUrl() + "/search.json", "rate_limit_per_minute", 600));

        assertThat(points).hasSize(1);
        assertThat(points.get(0).getValue()).isEqualByComparingTo("78");
        assertThat(points.get(0).getRawData()).contains("google_serpapi");

        // 公开 RSS + Suggest 模式
        server.enqueue(new MockResponse().setBody("""
                <rss><channel>
                  <item><title>AI Agents</title><ht:approx_traffic>50K+</ht:approx_traffic></item>
                </channel></rss>
                """));
        server.enqueue(new MockResponse().setBody("""
                ["AI", ["AI agents", "AI tools", "AI SaaS"]]
                """));

        List<TrendDataPoint> pubPoints = connector.fetch(
                "AI", today, today,
                Map.of("rss_url", baseUrl() + "/rss", "suggest_url", baseUrl() + "/suggest", "rate_limit_per_minute", 600));

        assertThat(pubPoints).hasSize(1);
        assertThat(pubPoints.get(0).getValue().intValue()).isGreaterThanOrEqualTo(60);
        assertThat(pubPoints.get(0).getRawData()).contains("google_public");
    }

    @Test
    @DisplayName("RedditConnector: 公开 JSON 正常抓取、403 自动回退 Arctic Shift 与 OAuth2 模式")
    void reddit_publicArcticShiftFallbackAndOAuth() throws Exception {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        long ts = today.atStartOfDay().plusHours(8).toEpochSecond(ZoneOffset.UTC);

        // 1. 公开 JSON 模式
        server.enqueue(new MockResponse().setBody("""
                {
                  "data": {
                    "children": [
                      {
                        "data": {
                          "title": "Best AI market research tools?",
                          "subreddit_name_prefixed": "r/SaaS",
                          "score": 120,
                          "num_comments": 35,
                          "created_utc": %d
                        }
                      }
                    ]
                  }
                }
                """.formatted(ts)));

        RedditConnector connector = new RedditConnector(httpUtils, objectMapper, rateLimiter, false);
        List<TrendDataPoint> pubPoints = connector.fetch(
                "AI", today, today, Map.of("public_url", baseUrl(), "rate_limit_per_minute", 600));

        assertThat(pubPoints).hasSize(1);
        assertThat(pubPoints.get(0).getValue()).isEqualByComparingTo("165");
        assertThat(pubPoints.get(0).getRawData()).contains("reddit_public");

        // 2. 公开接口 403 -> 自动回退 Arctic Shift
        server.enqueue(new MockResponse().setResponseCode(403).setBody("Blocked"));
        server.enqueue(new MockResponse().setBody("""
                {
                  "data": [
                    {
                      "title": "AI pricing benchmarks for B2B",
                      "subreddit": "SaaS",
                      "score": 50,
                      "num_comments": 12,
                      "created_utc": %d
                    },
                    {
                      "title": "Unrelated topic",
                      "subreddit": "SaaS",
                      "score": 999,
                      "num_comments": 100,
                      "created_utc": %d
                    }
                  ]
                }
                """.formatted(ts, ts)));

        List<TrendDataPoint> fallbackPoints = connector.fetch(
                "AI", today, today,
                Map.of("public_url", baseUrl(), "archive_api_url", baseUrl(), "rate_limit_per_minute", 600));

        assertThat(fallbackPoints).hasSize(1);
        // 短词本地过滤只命中第一条: 10 + 50 + 12 = 72
        assertThat(fallbackPoints.get(0).getValue()).isEqualByComparingTo("72");
        assertThat(fallbackPoints.get(0).getRawData()).contains("reddit_arctic_shift");

        // 3. OAuth2 模式 (postForm + Bearer)
        server.enqueue(new MockResponse().setBody("{\"access_token\":\"tok-123\"}"));
        server.enqueue(new MockResponse().setBody("""
                {
                  "data": {
                    "children": [
                      {
                        "data": {
                          "title": "OAuth post",
                          "subreddit_name_prefixed": "r/startups",
                          "score": 40,
                          "num_comments": 10,
                          "created_utc": %d
                        }
                      }
                    ]
                  }
                }
                """.formatted(ts)));

        List<TrendDataPoint> oauthPoints = connector.fetch(
                "SaaS", today, today,
                Map.of(
                        "client_id", "cid",
                        "client_secret", "csec",
                        "auth_url", baseUrl(),
                        "oauth_url", baseUrl(),
                        "rate_limit_per_minute", 600
                ));

        assertThat(oauthPoints).hasSize(1);
        assertThat(oauthPoints.get(0).getValue()).isEqualByComparingTo("60");
        assertThat(oauthPoints.get(0).getRawData()).contains("reddit_oauth");

        // 校验 OAuth token 请求使用了 POST
        server.takeRequest(); // pub
        server.takeRequest(); // 403
        server.takeRequest(); // arctic
        RecordedRequest tokenReq = server.takeRequest();
        assertThat(tokenReq.getMethod()).isEqualTo("POST");
        assertThat(tokenReq.getHeader("Authorization")).startsWith("Basic ");
    }

    @Test
    @DisplayName("TwitterConnector & G2Connector: 凭证校验与真实响应解析")
    void twitterAndG2_validateCredentialsAndParse() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        TwitterConnector twitter = new TwitterConnector(httpUtils, objectMapper, rateLimiter, false);
        G2Connector g2 = new G2Connector(httpUtils, objectMapper, rateLimiter, false);

        assertThat(twitter.healthCheck(Map.of())).isFalse();
        assertThat(g2.healthCheck(Map.of())).isFalse();
        assertThatThrownBy(() -> twitter.fetch("AI", today, today, Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bearer_token");
        assertThatThrownBy(() -> g2.fetch("CRM", today, today, Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("api_key");

        String startIso = Instant.now().toString();
        server.enqueue(new MockResponse().setBody("""
                {
                  "data": [
                    {"start": "%s", "end": "%s", "tweet_count": 321}
                  ]
                }
                """.formatted(startIso, startIso)));

        // 兼容旧版 api_key 作为 Bearer Token
        List<TrendDataPoint> twPoints = twitter.fetch(
                "AI", today.minusDays(1), today.plusDays(1),
                Map.of("api_key", "legacy-token", "base_url", baseUrl(), "rate_limit_per_minute", 600));
        assertThat(twPoints).hasSize(1);
        assertThat(twPoints.get(0).getValue()).isEqualByComparingTo("321");

        server.enqueue(new MockResponse().setBody("""
                {
                  "data": [
                    {"attributes": {"name": "Zendesk", "review_count": 5800, "star_rating": 4.4, "domain": "zendesk.com"}}
                  ]
                }
                """));
        List<TrendDataPoint> g2Points = g2.fetch(
                "Zendesk", today, today,
                Map.of("api_key", "g2-secret", "base_url", baseUrl(), "rate_limit_per_minute", 600));
        assertThat(g2Points).hasSize(1);
        assertThat(g2Points.get(0).getValue()).isEqualByComparingTo("5800");
    }

    @Test
    @DisplayName("默认严格模式下所有连接器均拦截 SSRF 地址")
    void strictModeConnectorsRejectSsrfUrls() {
        LocalDate today = LocalDate.now();
        GoogleTrendsConnector google = new GoogleTrendsConnector(httpUtils, objectMapper, rateLimiter);
        RedditConnector reddit = new RedditConnector(httpUtils, objectMapper, rateLimiter);
        TwitterConnector twitter = new TwitterConnector(httpUtils, objectMapper, rateLimiter);
        G2Connector g2 = new G2Connector(httpUtils, objectMapper, rateLimiter);

        assertThatThrownBy(() -> google.fetch("AI", today, today,
                Map.of("api_key", "k", "serpapi_url", "http://169.254.169.254/latest/meta-data/")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> reddit.fetch("AI", today, today,
                Map.of("public_url", "http://127.0.0.1:8080")))
                .isInstanceOf(IllegalStateException.class)
                .hasCauseInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> twitter.fetch("AI", today, today,
                Map.of("bearer_token", "t", "base_url", "https://evil.com/2")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> g2.fetch("CRM", today, today,
                Map.of("api_key", "k", "base_url", "https://127.0.0.1/api")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
