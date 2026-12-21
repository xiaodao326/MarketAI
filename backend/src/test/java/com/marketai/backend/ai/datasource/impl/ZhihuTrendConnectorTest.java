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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("知乎热榜连接器单元测试")
@ExtendWith(MockitoExtension.class)
class ZhihuTrendConnectorTest {

    private static final String HOT_LIST_URL =
            "https://www.zhihu.com/api/v3/feed/topstory/hot-lists/total?limit=50";
    private static final LocalDate TODAY = LocalDate.now();

    /** 真实接口 data[] 结构的裁剪样例：4 条命中 AI，其中一条缺 follower_count */
    private static final String SAMPLE_JSON = """
            {
              "data": [
                {"target": {"title": "AI 大模型最新进展", "excerpt": "行业观察",
                  "metrics": {"answer_count": 100, "follower_count": 5000}}},
                {"target": {"title": "科技新品发布", "excerpt": "AI 赋能硬件",
                  "metrics": {"answer_count": 30, "follower_count": 200}}},
                {"target": {"title": "娱乐八卦", "excerpt": "与关键词无关",
                  "metrics": {"answer_count": 999, "follower_count": 9999}}},
                {"target": {"title": "AI 创业问答",
                  "metrics": {"answer_count": 40}}},
                {"target": {"title": "AI 伦理讨论", "excerpt": "观点",
                  "metrics": {"follower_count": 1000}}}
              ]
            }
            """;

    /** 字段缺失/空值样例, 用于验证解析容错 */
    private static final String DIRTY_JSON = """
            {
              "data": [
                {},
                {"target": null},
                {"target": {}},
                {"target": {"title": null, "excerpt": null, "metrics": null}},
                {"target": {"title": "AI 话题", "metrics": null}}
              ]
            }
            """;

    @Mock
    private HttpUtils httpUtils;

    @Mock
    private SourceRateLimiter rateLimiter;

    @Mock
    private RobotsTxtChecker robotsTxtChecker;

    private ZhihuTrendConnector connector;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        connector = new ZhihuTrendConnector(httpUtils, rateLimiter, robotsTxtChecker);
        // 默认允许 robots；需要禁止的用例自行覆盖
        lenient().when(robotsTxtChecker.isAllowed(anyString(), anyString(), anyBoolean())).thenReturn(true);
    }

    @Test
    @DisplayName("多条目命中时关注数求和、排名取最佳，输出两个点")
    void shouldAggregateMatchedItems() throws Exception {
        when(httpUtils.getJson(eq(HOT_LIST_URL), anyMap())).thenReturn(json(SAMPLE_JSON));

        List<TrendDataPoint> points = connector.fetch("AI", TODAY, TODAY, Map.of());

        assertThat(points).hasSize(2);
        TrendDataPoint mentions = findMetric(points, "social_mentions");
        TrendDataPoint rank = findMetric(points, "social_rank");

        // 5000 + 200 + 40(缺 follower_count 回退 answer_count) + 1000
        assertThat(mentions.getValue()).isEqualByComparingTo("6240");
        assertThat(rank.getValue()).isEqualByComparingTo("1");
        assertThat(mentions.getDataDate()).isEqualTo(TODAY);
        assertThat(mentions.getSource()).isEqualTo("zhihu");
        assertThat(mentions.getKeyword()).isEqualTo("AI");
        assertThat(mentions.getConfidence()).isEqualByComparingTo("1");
        // raw_data 为命中条目数组, 最多 5 条, 且两个指标共用
        assertThat(mentions.getRawData())
                .contains("AI 大模型最新进展", "科技新品发布", "AI 创业问答", "AI 伦理讨论")
                .doesNotContain("娱乐八卦");
        assertThat(objectMapper.readTree(mentions.getRawData()).isArray()).isTrue();
        assertThat(rank.getRawData()).isEqualTo(mentions.getRawData());
    }

    @Test
    @DisplayName("未命中关键词时仍输出两个 0 值点，raw_data 为空")
    void shouldOutputZeroPointsWhenNoKeywordMatched() throws Exception {
        when(httpUtils.getJson(eq(HOT_LIST_URL), anyMap())).thenReturn(json(SAMPLE_JSON));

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
    @DisplayName("字段缺失或为空时不抛 NPE，按 0 值容错")
    void shouldTolerateMissingFields() throws Exception {
        when(httpUtils.getJson(eq(HOT_LIST_URL), anyMap())).thenReturn(json(DIRTY_JSON));

        assertThatCode(() -> {
            List<TrendDataPoint> points = connector.fetch("AI", TODAY, TODAY, Map.of());
            assertThat(points).hasSize(2);
            assertThat(findMetric(points, "social_mentions").getValue()).isEqualByComparingTo("0");
            assertThat(findMetric(points, "social_rank").getValue()).isEqualByComparingTo("5");
        }).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("项目有 3 个关键词时只请求一次热榜，并输出 6 个点")
    void shouldRequestHotListOnlyOnceForProject() throws Exception {
        when(httpUtils.getJson(eq(HOT_LIST_URL), anyMap())).thenReturn(json(SAMPLE_JSON));
        Project project = Project.builder().keywords(List.of("AI", "科技", "娱乐")).build();

        List<TrendDataPoint> points = connector.fetchForProject(project, TODAY, TODAY, Map.of());

        assertThat(points).hasSize(6);
        assertThat(points).extracting(TrendDataPoint::getKeyword)
                .containsExactly("AI", "AI", "科技", "科技", "娱乐", "娱乐");
        verify(httpUtils, times(1)).getJson(eq(HOT_LIST_URL), anyMap());
        verify(rateLimiter, times(1)).acquire(eq("zhihu"), eq(20));
    }

    @Test
    @DisplayName("robots.txt 禁止时不发起 HTTP，返回空列表")
    void shouldReturnEmptyWhenRobotsDisallowed() {
        when(robotsTxtChecker.isAllowed(anyString(), anyString(), anyBoolean())).thenReturn(false);

        List<TrendDataPoint> points = connector.fetch("AI", TODAY, TODAY, Map.of());

        assertThat(points).isEmpty();
        verifyNoInteractions(httpUtils);
        verify(rateLimiter, never()).acquire(anyString(), anyInt());
    }

    @Test
    @DisplayName("接口返回 403 时降级为空列表而不是抛异常")
    void shouldDegradeToEmptyOn403() {
        when(httpUtils.getJson(eq(HOT_LIST_URL), anyMap()))
                .thenThrow(new DataSourceHttpException(403, "HTTP 403: " + HOT_LIST_URL));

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
        when(httpUtils.getJson(eq(HOT_LIST_URL), anyMap()))
                .thenThrow(new DataSourceHttpException(403, "HTTP 403: " + HOT_LIST_URL));
        Project project = Project.builder().keywords(List.of("AI")).build();

        ProjectFetchResult result = connector.fetchForProjectResult(project, TODAY, TODAY, Map.of());

        assertThat(result.getPoints()).isEmpty();
        assertThat(result.getDegradedUnits()).isEqualTo(1);
        assertThat(result.getDegradedReason()).isEqualTo("robots/403");
    }

    @Test
    @DisplayName("5xx 与网络异常向上抛出，由采集器重试")
    void shouldRethrowServerAndNetworkErrors() {
        when(httpUtils.getJson(eq(HOT_LIST_URL), anyMap()))
                .thenThrow(new DataSourceHttpException(500, "HTTP 500: " + HOT_LIST_URL))
                .thenThrow(new DataSourceHttpException(-1, "请求失败: " + HOT_LIST_URL));

        assertThatThrownBy(() -> connector.fetch("AI", TODAY, TODAY, Map.of()))
                .isInstanceOf(DataSourceHttpException.class)
                .hasFieldOrPropertyWithValue("statusCode", 500);
        assertThatThrownBy(() -> connector.fetch("AI", TODAY, TODAY, Map.of()))
                .isInstanceOf(DataSourceHttpException.class)
                .hasFieldOrPropertyWithValue("statusCode", -1);
    }

    @Test
    @DisplayName("响应缺少 data 数组时抛出结构异常")
    void shouldThrowWhenDataMissing() throws Exception {
        when(httpUtils.getJson(eq(HOT_LIST_URL), anyMap())).thenReturn(json("{\"result\":{}}"));

        assertThatThrownBy(() -> connector.fetch("AI", TODAY, TODAY, Map.of()))
                .isInstanceOf(DataSourceHttpException.class)
                .hasMessageContaining("知乎热榜响应结构异常")
                .hasFieldOrPropertyWithValue("statusCode", -1);
    }

    @Test
    @DisplayName("base_url 结尾斜杠会被归一化，不产生双斜杠")
    void shouldNormalizeBaseUrlTrailingSlash() throws Exception {
        when(httpUtils.getJson(eq("https://example.com/api/v3/feed/topstory/hot-lists/total?limit=50"),
                anyMap())).thenReturn(json(SAMPLE_JSON));

        connector.fetch("AI", TODAY, TODAY, Map.of("base_url", "https://example.com/"));

        verify(httpUtils).getJson(
                eq("https://example.com/api/v3/feed/topstory/hot-lists/total?limit=50"), anyMap());
    }

    @Test
    @DisplayName("健康检查：有效响应为 true，robots/403/异常为 false")
    void shouldHealthCheck() throws Exception {
        when(httpUtils.getJson(eq(HOT_LIST_URL), anyMap()))
                .thenReturn(json(SAMPLE_JSON))
                .thenThrow(new DataSourceHttpException(403, "HTTP 403: " + HOT_LIST_URL))
                .thenThrow(new DataSourceHttpException(-1, "请求失败: " + HOT_LIST_URL));

        assertThat(connector.healthCheck(Map.of())).isTrue();
        assertThat(connector.healthCheck(Map.of())).isFalse();
        assertThat(connector.healthCheck(Map.of())).isFalse();

        when(robotsTxtChecker.isAllowed(anyString(), anyString(), anyBoolean())).thenReturn(false);
        assertThat(connector.healthCheck(Map.of())).isFalse();
    }

    @Test
    @DisplayName("忽略大小写匹配关键词并在配置 cookie_token 时透传 Cookie 头")
    void shouldMatchCaseInsensitivelyAndAttachCookie() throws Exception {
        when(httpUtils.getJson(eq(HOT_LIST_URL), anyMap())).thenReturn(json(SAMPLE_JSON));

        List<TrendDataPoint> points = connector.fetch("ai", TODAY, TODAY,
                Map.of("cookie_token", "z_c0=test-cookie"));

        assertThat(findMetric(points, "social_mentions").getValue()).isEqualByComparingTo("6240");
        verify(httpUtils).getJson(eq(HOT_LIST_URL), eq(Map.of(
                "User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
                "Referer", "https://www.zhihu.com/hot",
                "Accept", "application/json",
                "Cookie", "z_c0=test-cookie"
        )));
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
}
