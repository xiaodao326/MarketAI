package com.marketai.backend.ai.datasource.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.dto.ProjectFetchResult;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.util.DataSourceHttpException;
import com.marketai.backend.ai.datasource.util.HttpUtils;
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
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("NewsNow 热榜连接器")
class NewsNowHotListConnectorTest {

    private static final String BASE_URL = "http://newsnow.test:4444";
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 5);

    @Mock
    private HttpUtils httpUtils;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private NewsNowHotListConnector connector;

    @BeforeEach
    void setUp() {
        connector = new NewsNowHotListConnector(httpUtils, objectMapper, BASE_URL);
    }

    @Test
    @DisplayName("按关键词匹配多个平台热榜，输出命中数与最佳排名")
    void shouldMatchBoardsAndAggregateRank() throws Exception {
        when(httpUtils.getJson(contains("id=weibo"), anyMap())).thenReturn(json("""
                {"status":"success","items":[
                  {"title":"AI客服新品发布","url":"https://weibo.com/1"},
                  {"title":"无关热搜","url":"https://weibo.com/2"}
                ]}
                """));
        when(httpUtils.getJson(contains("id=zhihu"), anyMap())).thenReturn(json("""
                {"status":"success","items":[
                  {"title":"如何评价 AI客服","url":"https://zhihu.com/1","extra":{"info":"1200 万热度"}},
                  {"title":"其他问题","url":"https://zhihu.com/2"}
                ]}
                """));
        when(httpUtils.getJson(contains("id=baidu"), anyMap())).thenReturn(json("""
                {"status":"success","items":[{"title":"其他百度热搜","url":"https://baidu.com/1"}]}
                """));

        ProjectFetchResult result = connector.fetchForProjectResult(
                project("AI客服"), TODAY.minusDays(6), TODAY, Map.of());

        assertThat(result.getDegradedUnits()).isZero();
        assertThat(result.getPoints()).hasSize(2);
        TrendDataPoint mentions = result.getPoints().get(0);
        assertThat(mentions.getMetricType()).isEqualTo("social_mentions");
        assertThat(mentions.getSource()).isEqualTo("newsnow");
        assertThat(mentions.getValue()).isEqualByComparingTo("2");
        assertThat(mentions.getConfidence()).isEqualByComparingTo("0.80");
        assertThat(mentions.getRawData()).contains("AI客服新品发布", "如何评价 AI客服");
        assertThat(result.getPoints().get(1).getValue()).isEqualByComparingTo("1");
    }

    @Test
    @DisplayName("关键词可命中热榜摘要 hover，而不只是标题")
    void shouldMatchHoverText() throws Exception {
        when(httpUtils.getJson(contains("id=weibo"), anyMap())).thenReturn(json(
                "{\"status\":\"success\",\"items\":[{\"title\":\"热搜标题\",\"url\":\"u\",\"extra\":{\"hover\":\"正文提到 AI客服\"}}]}"));
        when(httpUtils.getJson(contains("id=zhihu"), anyMap())).thenReturn(json("{\"status\":\"success\",\"items\":[]}"));
        when(httpUtils.getJson(contains("id=baidu"), anyMap())).thenReturn(json("{\"status\":\"success\",\"items\":[]}"));

        List<TrendDataPoint> points = connector.fetchForProject(project("AI客服"),
                TODAY.minusDays(6), TODAY, Map.of());

        assertThat(points.get(0).getValue()).isEqualByComparingTo("1");
    }

    @Test
    @DisplayName("单个平台失败时保留其他平台数据并标记降级")
    void shouldKeepPartialDataWhenOnePlatformFails() throws Exception {
        when(httpUtils.getJson(contains("id=weibo"), anyMap())).thenReturn(json(
                "{\"status\":\"success\",\"items\":[{\"title\":\"AI客服\",\"url\":\"u\"}]}"));
        when(httpUtils.getJson(contains("id=zhihu"), anyMap()))
                .thenThrow(new DataSourceHttpException(500, "boom"));
        when(httpUtils.getJson(contains("id=baidu"), anyMap())).thenReturn(json("{\"status\":\"success\",\"items\":[]}"));

        ProjectFetchResult result = connector.fetchForProjectResult(
                project("AI客服"), TODAY.minusDays(6), TODAY, Map.of());

        assertThat(result.getDegradedUnits()).isEqualTo(1);
        assertThat(result.getPoints()).hasSize(2);
        assertThat(result.getPoints().get(0).getValue()).isEqualByComparingTo("1");
    }

    @Test
    @DisplayName("全部平台失败时返回空降级结果而不是伪造 0 命中")
    void shouldFailWhenAllPlatformsFail() {
        when(httpUtils.getJson(contains("id=weibo"), anyMap()))
                .thenThrow(new DataSourceHttpException(500, "boom"));
        when(httpUtils.getJson(contains("id=zhihu"), anyMap()))
                .thenThrow(new DataSourceHttpException(500, "boom"));
        when(httpUtils.getJson(contains("id=baidu"), anyMap()))
                .thenThrow(new DataSourceHttpException(500, "boom"));

        ProjectFetchResult result = connector.fetchForProjectResult(
                project("AI客服"), TODAY.minusDays(6), TODAY, Map.of());

        assertThat(result.getPoints()).isEmpty();
        assertThat(result.getDegradedUnits()).isPositive();
        assertThat(result.getDegradedReason()).contains("不可用");
    }

    @Test
    @DisplayName("健康检查读取第一平台 status/items")
    void shouldHealthCheckFirstPlatform() throws Exception {
        when(httpUtils.getJson(contains("id=weibo"), anyMap())).thenReturn(json(
                "{\"status\":\"success\",\"items\":[]}"));
        assertThat(connector.healthCheck(Map.of())).isTrue();
    }

    @Test
    @DisplayName("健康检查异常返回 false")
    void shouldReturnFalseWhenHealthCheckFails() {
        when(httpUtils.getJson(anyString(), anyMap()))
                .thenThrow(new DataSourceHttpException(500, "boom"));
        assertThat(connector.healthCheck(Map.of())).isFalse();
    }

    private Project project(String... keywords) {
        return Project.builder().id(107L).keywords(List.of(keywords)).build();
    }

    private JsonNode json(String value) throws Exception {
        return objectMapper.readTree(value);
    }
}
