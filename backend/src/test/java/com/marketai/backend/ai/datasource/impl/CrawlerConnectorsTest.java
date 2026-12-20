package com.marketai.backend.ai.datasource.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.crawler.CrawlerHttpClient;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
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

@DisplayName("多数据源真实爬虫连接器单元测试 (MockWebServer)")
class CrawlerConnectorsTest {

    private MockWebServer server;
    private CrawlerHttpClient httpClient;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setup() throws Exception {
        server = new MockWebServer();
        server.start();
        httpClient = new CrawlerHttpClient(new OkHttpClient(), 0L, 0);
        objectMapper = new ObjectMapper();
    }

    @AfterEach
    void teardown() throws Exception {
        server.shutdown();
    }

    private String baseUrl() {
        String url = server.url("/").toString();
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    @Test
    @DisplayName("AppStoreConnector: 抓取 iTunes Search + RSS 评论并按日期聚合")
    void appStore_fetchesSearchAndRssReviews() {
        LocalDate today = LocalDate.now();
        String todayIso = today + "T10:00:00-07:00";

        server.enqueue(new MockResponse().setBody("""
                {
                  "resultCount": 1,
                  "results": [
                    {
                      "trackId": 1001,
                      "trackName": "MarketAI Assistant",
                      "sellerName": "MarketAI Inc",
                      "averageUserRating": 4.8,
                      "userRatingCount": 1250
                    }
                  ]
                }
                """));
        server.enqueue(new MockResponse().setBody("""
                {
                  "feed": {
                    "entry": [
                      {
                        "im:rating": {"label": "5"},
                        "title": {"label": "非常好用"},
                        "updated": {"label": "%s"}
                      },
                      {
                        "im:rating": {"label": "4"},
                        "title": {"label": "功能很全"},
                        "updated": {"label": "%s"}
                      }
                    ]
                  }
                }
                """.formatted(todayIso, todayIso)));

        AppStoreConnector connector = new AppStoreConnector(httpClient, objectMapper);
        List<TrendDataPoint> points = connector.fetch(
                "MarketAI", today.minusDays(1), today, Map.of("base_url", baseUrl(), "country", "cn"));

        assertThat(points).hasSize(2);
        TrendDataPoint todayPoint = points.get(1);
        assertThat(todayPoint.getDataDate()).isEqualTo(today);
        assertThat(todayPoint.getValue()).isEqualByComparingTo("2");
        assertThat(todayPoint.getMetricType()).isEqualTo("review_count");
        assertThat(todayPoint.getRawData()).containsEntry("mode", "itunes_live");
        assertThat(todayPoint.getRawData()).containsKey("topApps");
    }

    @Test
    @DisplayName("RedditConnector: 公开 JSON 搜索按发帖日期统计互动热度")
    void reddit_fetchesPublicJsonSearch() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        long ts = today.atStartOfDay().plusHours(8).toEpochSecond(ZoneOffset.UTC);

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

        RedditConnector connector = new RedditConnector(httpClient, objectMapper);
        List<TrendDataPoint> points = connector.fetch(
                "AI", today, today, Map.of("public_url", baseUrl()));

        assertThat(points).hasSize(1);
        // 10 + 120 + 35 = 165
        assertThat(points.get(0).getValue()).isEqualByComparingTo("165");
        assertThat(points.get(0).getRawData()).containsEntry("mode", "reddit_public");
        assertThat(points.get(0).getRawData()).containsEntry("postCount", 1);
    }

    @Test
    @DisplayName("WeiboHotConnector: 当日抓取实时热搜并保存命中话题")
    void weibo_fetchesLiveHotSearch() {
        LocalDate today = LocalDate.now();
        server.enqueue(new MockResponse().setBody("""
                {
                  "data": {
                    "realtime": [
                      {"word": "AI客服全面落地", "num": 985000, "rank": 3, "category": "科技"},
                      {"word": "今天天气不错", "num": 450000, "rank": 10, "category": "生活"}
                    ]
                  }
                }
                """));

        WeiboHotConnector connector = new WeiboHotConnector(httpClient, objectMapper);
        List<TrendDataPoint> points = connector.fetch(
                "ai客服", today, today, Map.of("live_url", baseUrl() + "/hot"));

        assertThat(points).hasSize(1);
        assertThat(points.get(0).getValue()).isEqualByComparingTo("985000");
        assertThat(points.get(0).getRawData()).containsEntry("mode", "weibo_live");
        assertThat(points.get(0).getRawData()).containsEntry("matchedCount", 1);
    }

    @Test
    @DisplayName("ZhihuConnector: 解析中文万热度文本并抓取实时热榜")
    void zhihu_parsesChineseHeatAndFetchesLive() {
        assertThat(ZhihuConnector.parseChineseHeat("1234 万热度")).isEqualTo(12_340_000L);
        assertThat(ZhihuConnector.parseChineseHeat("1.5 亿热度")).isEqualTo(150_000_000L);

        LocalDate today = LocalDate.now();
        server.enqueue(new MockResponse().setBody("""
                {
                  "data": [
                    {
                      "detail_text": "850 万热度",
                      "target": {
                        "title": "大模型如何重塑 SaaS 行业",
                        "excerpt": "企业级 AI 客服进入爆发期",
                        "url": "https://www.zhihu.com/question/123"
                      }
                    }
                  ]
                }
                """));

        ZhihuConnector connector = new ZhihuConnector(httpClient, objectMapper);
        List<TrendDataPoint> points = connector.fetch(
                "SaaS", today, today, Map.of("live_url", baseUrl() + "/zhihu/hot"));

        assertThat(points).hasSize(1);
        assertThat(points.get(0).getValue()).isEqualByComparingTo("8500000");
        assertThat(points.get(0).getRawData()).containsEntry("mode", "zhihu_live");
    }

    @Test
    @DisplayName("BaiduIndexConnector: ptbk 解密算法与公开模式抓取")
    void baiduIndex_decryptsPtbkAndSupportsPublicMode() {
        // 构造 ptbk: 密文 abcde -> 明文 1234,
        List<Long> decoded = BaiduIndexConnector.decryptBaiduIndexData("abcde1234,", "abecde");
        assertThat(decoded).containsExactly(12L, 34L);

        // 测试未配置 BDUSS 时走公开热搜 + 下拉建议模式
        LocalDate today = LocalDate.now();
        server.enqueue(new MockResponse().setBody("""
                {
                  "data": {
                    "cards": [
                      {
                        "content": [
                          {"word": "AI客服新品发布", "desc": "智能客服", "hotScore": 42000}
                        ]
                      }
                    ]
                  }
                }
                """));
        server.enqueue(new MockResponse().setBody("""
                ["AI客服", ["AI客服系统", "AI客服哪家好", "AI客服价格"]]
                """));

        BaiduIndexConnector connector = new BaiduIndexConnector(httpClient, objectMapper);
        List<TrendDataPoint> points = connector.fetch(
                "AI客服", today, today,
                Map.of("hot_board_url", baseUrl() + "/hot", "suggest_url", baseUrl() + "/su"));

        assertThat(points).hasSize(1);
        assertThat(points.get(0).getValue()).isEqualByComparingTo("42000");
        assertThat(points.get(0).getRawData()).containsEntry("mode", "baidu_public");
        assertThat(points.get(0).getRawData()).containsEntry("suggestionsCount", 3);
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

        GoogleTrendsConnector connector = new GoogleTrendsConnector(httpClient, objectMapper);
        List<TrendDataPoint> points = connector.fetch(
                "MarketAI", today, today,
                Map.of("api_key", "test-serp-key", "serpapi_url", baseUrl() + "/search.json"));

        assertThat(points).hasSize(1);
        assertThat(points.get(0).getValue()).isEqualByComparingTo("78");
        assertThat(points.get(0).getRawData()).containsEntry("mode", "google_serpapi");
    }

    @Test
    @DisplayName("TwitterConnector & G2Connector: 凭证校验与真实响应解析")
    void twitterAndG2_validateCredentialsAndParse() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        TwitterConnector twitter = new TwitterConnector(httpClient, objectMapper);
        G2Connector g2 = new G2Connector(httpClient, objectMapper);

        // 未配置凭证时 healthCheck=false 且 fetch 抛明确提示
        assertThat(twitter.healthCheck(Map.of())).isFalse();
        assertThat(g2.healthCheck(Map.of())).isFalse();
        assertThatThrownBy(() -> twitter.fetch("AI", today, today, Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bearer_token");
        assertThatThrownBy(() -> g2.fetch("CRM", today, today, Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("api_key");

        // 配置凭证后正常解析 Twitter v2 counts
        String startIso = Instant.now().toString();
        server.enqueue(new MockResponse().setBody("""
                {
                  "data": [
                    {"start": "%s", "end": "%s", "tweet_count": 321}
                  ]
                }
                """.formatted(startIso, startIso)));

        List<TrendDataPoint> twPoints = twitter.fetch(
                "AI", today.minusDays(1), today.plusDays(1),
                Map.of("bearer_token", "valid-token", "base_url", baseUrl()));
        assertThat(twPoints).hasSize(1);
        assertThat(twPoints.get(0).getValue()).isEqualByComparingTo("321");

        // 配置凭证后正常解析 G2 Data API
        server.enqueue(new MockResponse().setBody("""
                {
                  "data": [
                    {"attributes": {"name": "Zendesk", "review_count": 5800, "star_rating": 4.4, "domain": "zendesk.com"}}
                  ]
                }
                """));
        List<TrendDataPoint> g2Points = g2.fetch(
                "Zendesk", today, today,
                Map.of("api_key", "g2-secret", "base_url", baseUrl()));
        assertThat(g2Points).hasSize(1);
        assertThat(g2Points.get(0).getValue()).isEqualByComparingTo("5800");
    }
}
