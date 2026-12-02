package com.marketai.backend.ai.datasource.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.dto.ProjectFetchResult;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.util.DataSourceHttpException;
import com.marketai.backend.ai.datasource.util.HttpUtils;
import com.marketai.backend.ai.datasource.util.RobotsTxtChecker;
import com.marketai.backend.ai.datasource.util.SourceRateLimiter;
import com.marketai.backend.entity.Project;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("微博热搜连接器单元测试")
@ExtendWith(MockitoExtension.class)
class WeiboHotConnectorTest {

    private static final String HOT_SEARCH_URL = "https://weibo.com/ajax/side/hotSearch";
    private static final LocalDate TODAY = LocalDate.now();

    /** 真实接口 data.realtime[] 结构的裁剪样例 */
    private static final String SAMPLE_JSON = """
            {
              "ok": 1,
              "data": {
                "realtime": [
                  {"word": "AI客服上线", "num": 123456, "rank": 3},
                  {"word": "AI绘画又火了", "num": 999, "rank": 1},
                  {"word": "科技新品发布", "num": 88888, "realpos": 8},
                  {"word": "娱乐八卦", "num": 999999, "rank": 1}
                ]
              }
            }
            """;

    @Mock
    private HttpUtils httpUtils;

    @Mock
    private SourceRateLimiter rateLimiter;

    @Mock
    private RobotsTxtChecker robotsTxtChecker;

    private WeiboHotConnector connector;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        connector = new WeiboHotConnector(httpUtils, rateLimiter, robotsTxtChecker);
        // 默认允许 robots；需要禁止的用例自行覆盖
        lenient().when(robotsTxtChecker.isAllowed(anyString(), anyString(), anyBoolean())).thenReturn(true);
    }

    @Test
    @DisplayName("命中关键词时输出热度和排名两个点，取热度最大的条目")
    void shouldMatchKeywordAndOutputMentionsAndRank() throws Exception {
        when(httpUtils.getJson(eq(HOT_SEARCH_URL), anyMap())).thenReturn(json(SAMPLE_JSON));

        List<TrendDataPoint> points = connector.fetch("AI", TODAY, TODAY, Map.of());

        assertThat(points).hasSize(2);
        TrendDataPoint mentions = findMetric(points, "social_mentions");
        TrendDataPoint rank = findMetric(points, "social_rank");

        // 两个条目都含 "AI"，取 num 更大的那一条（123456），而不是排名更靠前的 999
        assertThat(mentions.getValue()).isEqualByComparingTo("123456");
        assertThat(rank.getValue()).isEqualByComparingTo("3");
        assertThat(mentions.getDataDate()).isEqualTo(TODAY);
        assertThat(mentions.getSource()).isEqualTo("weibo");
        assertThat(mentions.getKeyword()).isEqualTo("AI");
        assertThat(mentions.getRawData()).contains("AI客服上线");
        assertThat(rank.getRawData()).isEqualTo(mentions.getRawData());
        assertThat(mentions.getConfidence()).isEqualByComparingTo("1");
    }

    @Test
    @DisplayName("未命中关键词时仍输出两个 0 值点，raw_data 为空")
    void shouldOutputZeroPointsWhenNoKeywordMatched() throws Exception {
        when(httpUtils.getJson(eq(HOT_SEARCH_URL), anyMap())).thenReturn(json(SAMPLE_JSON));

        List<TrendDataPoint> points = connector.fetch("不存在的关键词", TODAY, TODAY, Map.of());

        assertThat(points).hasSize(2);
        assertThat(points).allSatisfy(point -> {
            assertThat(point.getValue()).isEqualByComparingTo("0");
            assertThat(point.getDataDate()).isEqualTo(TODAY);
            assertThat(point.getRawData()).isNull();
        });
        assertThat(points).extracting(TrendDataPoint::getMetricType)
                .containsExactlyInAnyOrder("social_mentions", "social_rank");
    }

    @Test
    @DisplayName("项目有 3 个关键词时只请求一次热榜，并输出 6 个点")
    void shouldRequestHotSearchOnlyOnceForProject() throws Exception {
        when(httpUtils.getJson(eq(HOT_SEARCH_URL), anyMap())).thenReturn(json(SAMPLE_JSON));
        Project project = Project.builder().keywords(List.of("AI", "科技", "娱乐")).build();

        List<TrendDataPoint> points = connector.fetchForProject(project, TODAY, TODAY, Map.of());

        assertThat(points).hasSize(6);
        assertThat(points).extracting(TrendDataPoint::getKeyword)
                .containsExactly("AI", "AI", "科技", "科技", "娱乐", "娱乐");
        // 科技条目只有 realpos 字段，排名回退到 realpos
        assertThat(findMetric(kw(points, "科技"), "social_rank").getValue()).isEqualByComparingTo("8");
        verify(httpUtils, times(1)).getJson(eq(HOT_SEARCH_URL), anyMap());
        verify(rateLimiter, times(1)).acquire(eq("weibo"), eq(10));
    }

    @Test
    @DisplayName("robots.txt 禁止时不发起 HTTP，返回空列表")
    void shouldReturnEmptyWhenRobotsDisallowed() {
        when(robotsTxtChecker.isAllowed(anyString(), anyString(), anyBoolean())).thenReturn(false);

        List<TrendDataPoint> points = connector.fetch("AI", TODAY, TODAY, Map.of());

        assertThat(points).isEmpty();
        verifyNoInteractions(httpUtils);
        verify(rateLimiter, never()).acquire(anyString(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    @DisplayName("接口返回 403 时降级为空列表而不是抛异常")
    void shouldDegradeToEmptyOn403() {
        when(httpUtils.getJson(eq(HOT_SEARCH_URL), anyMap()))
                .thenThrow(new DataSourceHttpException(403, "HTTP 403: " + HOT_SEARCH_URL));

        assertThatCode(() -> {
            List<TrendDataPoint> points = connector.fetch("AI", TODAY, TODAY, Map.of());
            assertThat(points).isEmpty();
        }).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("项目级 robots 禁止时返回降级结果，供采集器记为非 success")
    void shouldReturnDegradedResultWhenRobotsDisallowedForProject() {
        when(robotsTxtChecker.isAllowed(anyString(), anyString(), anyBoolean())).thenReturn(false);
        Project project = Project.builder().keywords(List.of("AI")).build();

        ProjectFetchResult result = connector.fetchForProjectResult(project, TODAY, TODAY, Map.of());

        assertThat(result.getPoints()).isEmpty();
        assertThat(result.getDegradedUnits()).isEqualTo(1);
        assertThat(result.getDegradedReason()).isEqualTo("robots/403");
        verifyNoInteractions(httpUtils);
    }

    @Test
    @DisplayName("项目级接口 403 时返回降级结果而不是成功空列表")
    void shouldReturnDegradedResultOn403ForProject() {
        when(httpUtils.getJson(eq(HOT_SEARCH_URL), anyMap()))
                .thenThrow(new DataSourceHttpException(403, "HTTP 403: " + HOT_SEARCH_URL));
        Project project = Project.builder().keywords(List.of("AI")).build();

        ProjectFetchResult result = connector.fetchForProjectResult(project, TODAY, TODAY, Map.of());

        assertThat(result.getPoints()).isEmpty();
        assertThat(result.getDegradedUnits()).isEqualTo(1);
        assertThat(result.getDegradedReason()).isEqualTo("robots/403");
    }

    @Test
    @DisplayName("响应缺少 data.realtime 时抛出结构异常")
    void shouldThrowWhenRealtimeMissing() throws Exception {
        when(httpUtils.getJson(eq(HOT_SEARCH_URL), anyMap())).thenReturn(json("{\"ok\":1,\"data\":{}}"));

        assertThatThrownBy(() -> connector.fetch("AI", TODAY, TODAY, Map.of()))
                .isInstanceOf(DataSourceHttpException.class)
                .hasMessageContaining("微博热搜响应结构异常");
    }

    @Test
    @DisplayName("base_url 结尾斜杠会被归一化，不产生双斜杠")
    void shouldNormalizeBaseUrlTrailingSlash() throws Exception {
        when(httpUtils.getJson(eq("https://example.com/ajax/side/hotSearch"), anyMap()))
                .thenReturn(json(SAMPLE_JSON));

        connector.fetch("AI", TODAY, TODAY, Map.of("base_url", "https://example.com/"));

        verify(httpUtils).getJson(eq("https://example.com/ajax/side/hotSearch"), anyMap());
    }

    @Test
    @DisplayName("健康检查根据 data.realtime 判断，403 时返回 false")
    void shouldHealthCheck() throws Exception {
        when(httpUtils.getJson(eq(HOT_SEARCH_URL), anyMap()))
                .thenReturn(json(SAMPLE_JSON))
                .thenThrow(new DataSourceHttpException(403, "HTTP 403: " + HOT_SEARCH_URL));

        assertThat(connector.healthCheck(Map.of())).isTrue();
        assertThat(connector.healthCheck(Map.of())).isFalse();
    }

    private JsonNode json(String body) throws Exception {
        return objectMapper.readTree(body);
    }

    private static TrendDataPoint findMetric(List<TrendDataPoint> points, String metricType) {
        return points.stream()
                .filter(point -> metricType.equals(point.getMetricType()))
                .findFirst()
                .orElseThrow();
    }

    private static List<TrendDataPoint> kw(List<TrendDataPoint> points, String keyword) {
        return points.stream().filter(point -> keyword.equals(point.getKeyword())).toList();
    }
}
