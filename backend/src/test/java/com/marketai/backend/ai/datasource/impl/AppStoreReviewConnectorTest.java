package com.marketai.backend.ai.datasource.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.dto.ProjectFetchResult;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.util.DataSourceHttpException;
import com.marketai.backend.ai.datasource.util.HttpUtils;
import com.marketai.backend.ai.datasource.util.RobotsTxtChecker;
import com.marketai.backend.ai.datasource.util.SentimentAnalyzer;
import com.marketai.backend.ai.datasource.util.SourceRateLimiter;
import com.marketai.backend.entity.CompetitorApp;
import com.marketai.backend.entity.Project;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("App Store 评论连接器单元测试")
@ExtendWith(MockitoExtension.class)
class AppStoreReviewConnectorTest {

    private static final LocalDate TODAY = LocalDate.now();
    private static final String WECHAT_APP_ID = "414478124";
    private static final String QQ_APP_ID = "444934666";

    /** 两条评论（5 星、3 星）的 RSS 裁剪样例，首条 entry 为 app 元数据。 */
    private static final String SAMPLE_XML = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom" xmlns:im="http://itunes.apple.com/rss">
              <entry>
                <im:name>微信</im:name>
                <im:image>https://example.com/icon.png</im:image>
              </entry>
              <entry>
                <title>很好用</title>
                <content type="text">日常沟通非常方便</content>
                <im:rating>5</im:rating>
                <updated>2026-12-01T10:00:00-07:00</updated>
              </entry>
              <entry>
                <title>一般</title>
                <content type="text">功能还行但有点卡</content>
                <im:rating>3</im:rating>
                <updated>2026-12-01T11:00:00-07:00</updated>
              </entry>
            </feed>
            """;

    /** 只有 app 元数据、没有评论的 feed，用于验证无评论与分页终止。 */
    private static final String EMPTY_XML = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom" xmlns:im="http://itunes.apple.com/rss"/>
            """;

    @Mock
    private HttpUtils httpUtils;

    @Mock
    private SourceRateLimiter rateLimiter;

    @Mock
    private RobotsTxtChecker robotsTxtChecker;

    @Mock
    private SentimentAnalyzer sentimentAnalyzer;

    private AppStoreReviewConnector connector;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        connector = new AppStoreReviewConnector(httpUtils, rateLimiter, robotsTxtChecker, sentimentAnalyzer);
        // 默认允许 robots；需要禁止的用例自行覆盖
        lenient().when(robotsTxtChecker.isAllowed(anyString(), anyString(), anyBoolean())).thenReturn(true);
    }

    @Test
    @DisplayName("解析两条评论：输出评论数、平均评分、情感分三个点，raw_data 含 appId")
    void shouldParseReviewsAndOutputThreeMetrics() throws Exception {
        when(httpUtils.getXml(eq(pageUrl(WECHAT_APP_ID, 1)), anyMap())).thenReturn(SAMPLE_XML);
        when(httpUtils.getXml(eq(pageUrl(WECHAT_APP_ID, 2)), anyMap())).thenReturn(EMPTY_XML);
        when(sentimentAnalyzer.analyze(anyList(), anyDouble())).thenReturn(new BigDecimal("0.75"));
        Project project = projectWith(new CompetitorApp("微信", WECHAT_APP_ID));

        List<TrendDataPoint> points = connector.fetchForProject(project, TODAY, TODAY, Map.of());

        assertThat(points).hasSize(3);
        assertThat(points).extracting(TrendDataPoint::getMetricType)
                .containsExactlyInAnyOrder("review_count", "rating_avg", "sentiment_score");
        assertThat(findMetric(points, "review_count").getValue()).isEqualByComparingTo("2");
        assertThat(findMetric(points, "rating_avg").getValue()).isEqualByComparingTo("4.00");
        assertThat(findMetric(points, "sentiment_score").getValue()).isEqualByComparingTo("0.75");

        // 三个点共用同一份 keyword / 日期 / 置信度 / raw_data
        assertThat(points).allSatisfy(point -> {
            assertThat(point.getKeyword()).isEqualTo("微信");
            assertThat(point.getSource()).isEqualTo("app_store");
            assertThat(point.getDataDate()).isEqualTo(TODAY);
            assertThat(point.getConfidence()).isEqualByComparingTo("1");
            assertThat(point.getRawData()).contains(WECHAT_APP_ID);
        });
        JsonNode raw = objectMapper.readTree(findMetric(points, "review_count").getRawData());
        assertThat(raw.path("appId").asText()).isEqualTo(WECHAT_APP_ID);
        assertThat(raw.path("reviewCount").asInt()).isEqualTo(2);
        assertThat(raw.path("avgRating").decimalValue()).isEqualByComparingTo("4.00");
        assertThat(raw.path("sampleReviews")).hasSize(2);

        verify(sentimentAnalyzer).analyze(
                argThat(reviews -> reviews.size() == 2
                        && reviews.contains("日常沟通非常方便")
                        && reviews.contains("功能还行但有点卡")),
                eq(4.0));
    }

    @Test
    @DisplayName("无评论时输出三个 0 值点，且不调用情感分析")
    void shouldOutputZeroPointsWhenNoReviews() {
        when(httpUtils.getXml(eq(pageUrl(WECHAT_APP_ID, 1)), anyMap())).thenReturn(EMPTY_XML);
        Project project = projectWith(new CompetitorApp("微信", WECHAT_APP_ID));

        List<TrendDataPoint> points = connector.fetchForProject(project, TODAY, TODAY, Map.of());

        assertThat(points).hasSize(3);
        assertThat(points).allSatisfy(point -> assertThat(point.getValue()).isEqualByComparingTo("0"));
        assertThat(points).extracting(TrendDataPoint::getMetricType)
                .containsExactlyInAnyOrder("review_count", "rating_avg", "sentiment_score");
        verifyNoInteractions(sentimentAnalyzer);
    }

    @Test
    @DisplayName("单个 app 失败不影响其他 app，返回成功 app 的三个点并标记降级")
    void shouldContinueWhenOneAppFails() {
        when(httpUtils.getXml(eq(pageUrl(WECHAT_APP_ID, 1)), anyMap()))
                .thenThrow(new DataSourceHttpException(500, "HTTP 500: " + pageUrl(WECHAT_APP_ID, 1)));
        when(httpUtils.getXml(eq(pageUrl(QQ_APP_ID, 1)), anyMap())).thenReturn(SAMPLE_XML);
        when(httpUtils.getXml(eq(pageUrl(QQ_APP_ID, 2)), anyMap())).thenReturn(EMPTY_XML);
        when(sentimentAnalyzer.analyze(anyList(), anyDouble())).thenReturn(new BigDecimal("0.75"));
        Project project = projectWith(
                new CompetitorApp("微信", WECHAT_APP_ID),
                new CompetitorApp("QQ", QQ_APP_ID));

        ProjectFetchResult result = connector.fetchForProjectResult(project, TODAY, TODAY, Map.of());

        assertThat(result.getPoints()).hasSize(3);
        assertThat(result.getPoints()).allSatisfy(point -> assertThat(point.getKeyword()).isEqualTo("QQ"));
        assertThat(result.getDegradedUnits()).isEqualTo(1);
        assertThat(result.getDegradedReason()).isNotBlank();
    }

    @Test
    @DisplayName("单个 app 被 robots 禁止时计入降级，其他 app 仍返回数据")
    void shouldCountRobotsBlockedAppAsDegraded() {
        when(robotsTxtChecker.isAllowed(contains(WECHAT_APP_ID), anyString(), anyBoolean())).thenReturn(false);
        when(httpUtils.getXml(eq(pageUrl(QQ_APP_ID, 1)), anyMap())).thenReturn(SAMPLE_XML);
        when(httpUtils.getXml(eq(pageUrl(QQ_APP_ID, 2)), anyMap())).thenReturn(EMPTY_XML);
        when(sentimentAnalyzer.analyze(anyList(), anyDouble())).thenReturn(new BigDecimal("0.75"));
        Project project = projectWith(
                new CompetitorApp("微信", WECHAT_APP_ID),
                new CompetitorApp("QQ", QQ_APP_ID));

        ProjectFetchResult result = connector.fetchForProjectResult(project, TODAY, TODAY, Map.of());

        assertThat(result.getPoints()).hasSize(3);
        assertThat(result.getDegradedUnits()).isEqualTo(1);
    }

    @Test
    @DisplayName("全部 app 因瞬时错误失败时抛出最后一个异常，交由采集器重试")
    void shouldRethrowTransientFailureWhenAllAppsFail() {
        DataSourceHttpException lastFailure = new DataSourceHttpException(500, "second failure");
        when(httpUtils.getXml(eq(pageUrl(WECHAT_APP_ID, 1)), anyMap()))
                .thenThrow(new DataSourceHttpException(500, "first failure"));
        when(httpUtils.getXml(eq(pageUrl(QQ_APP_ID, 1)), anyMap()))
                .thenThrow(lastFailure);
        Project project = projectWith(
                new CompetitorApp("微信", WECHAT_APP_ID),
                new CompetitorApp("QQ", QQ_APP_ID));

        assertThatThrownBy(() -> connector.fetchForProjectResult(project, TODAY, TODAY, Map.of()))
                .isSameAs(lastFailure);
    }

    @Test
    @DisplayName("全部 app 因永久性错误降级时返回空的降级结果而不是抛异常")
    void shouldReturnDegradedResultWhenAllAppsPermanentlyFail() {
        when(httpUtils.getXml(eq(pageUrl(WECHAT_APP_ID, 1)), anyMap()))
                .thenThrow(new DataSourceHttpException(403, "HTTP 403"));
        when(httpUtils.getXml(eq(pageUrl(QQ_APP_ID, 1)), anyMap()))
                .thenThrow(new DataSourceHttpException(403, "HTTP 403"));
        Project project = projectWith(
                new CompetitorApp("微信", WECHAT_APP_ID),
                new CompetitorApp("QQ", QQ_APP_ID));

        ProjectFetchResult result = connector.fetchForProjectResult(project, TODAY, TODAY, Map.of());

        assertThat(result.getPoints()).isEmpty();
        assertThat(result.getDegradedUnits()).isEqualTo(2);
        assertThat(result.getDegradedReason()).isNotBlank();
    }

    @Test
    @DisplayName("空白关键词 fetch 直接返回空，不发外部请求")
    void shouldReturnEmptyForBlankKeywordFetch() {
        assertThat(connector.fetch("   ", TODAY, TODAY, Map.of())).isEmpty();
        assertThat(connector.fetch(null, TODAY, TODAY)).isEmpty();
        verifyNoInteractions(httpUtils, rateLimiter, robotsTxtChecker, sentimentAnalyzer);
    }

    @Test
    @DisplayName("健康检查：feed 可解析为 true，robots/403/网络异常为 false")
    void shouldHealthCheck() {
        // health_app_id 可能是 Integer，连接器需用 String.valueOf 归一化
        Map<String, Object> config = Map.of("health_app_id", 414478124);
        when(httpUtils.getXml(eq(pageUrl(WECHAT_APP_ID, 1)), anyMap()))
                .thenReturn(SAMPLE_XML)
                .thenThrow(new DataSourceHttpException(403, "HTTP 403"))
                .thenThrow(new DataSourceHttpException(-1, "请求失败"));

        assertThat(connector.healthCheck(config)).isTrue();
        assertThat(connector.healthCheck(config)).isFalse();
        assertThat(connector.healthCheck(config)).isFalse();

        when(robotsTxtChecker.isAllowed(anyString(), anyString(), anyBoolean())).thenReturn(false);
        assertThat(connector.healthCheck(config)).isFalse();
    }

    @Test
    @DisplayName("关键词试抓：通过 iTunes Search API 返回累计评分数、均分与样本评论")
    void shouldFetchByKeywordViaItunesSearch() throws Exception {
        JsonNode searchJson = objectMapper.readTree("""
                {
                  "resultCount": 1,
                  "results": [
                    {
                      "trackId": 414478124,
                      "trackName": "微信",
                      "sellerName": "Tencent",
                      "averageUserRating": 4.7,
                      "userRatingCount": 2500
                    }
                  ]
                }
                """);
        when(httpUtils.getJson(contains("/search?term="), anyMap())).thenReturn(searchJson);
        when(httpUtils.getXml(eq(pageUrl(WECHAT_APP_ID, 1)), anyMap())).thenReturn(SAMPLE_XML);

        List<TrendDataPoint> points = connector.fetch("微信", TODAY.minusDays(6), TODAY, Map.of("country", "cn"));

        assertThat(points).hasSize(2);
        assertThat(findMetric(points, "review_count").getValue()).isEqualByComparingTo("2500");
        assertThat(findMetric(points, "rating_avg").getValue()).isEqualByComparingTo("4.70");
        assertThat(findMetric(points, "review_count").getRawData()).contains("itunes_search").contains("微信");
    }

    private static Project projectWith(CompetitorApp... apps) {
        return Project.builder()
                .keywords(List.of("微信"))
                .competitorApps(List.of(apps))
                .build();
    }

    private static String pageUrl(String appId, int page) {
        return "https://itunes.apple.com/cn/rss/customerreviews/page=" + page
                + "/id=" + appId + "/sortby=mostrecent/xml";
    }

    private static TrendDataPoint findMetric(List<TrendDataPoint> points, String metricType) {
        return points.stream()
                .filter(point -> metricType.equals(point.getMetricType()))
                .findFirst()
                .orElseThrow();
    }
}
