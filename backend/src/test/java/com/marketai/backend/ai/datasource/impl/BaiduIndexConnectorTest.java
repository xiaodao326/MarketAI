package com.marketai.backend.ai.datasource.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.dto.ProjectFetchResult;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.util.HttpUtils;
import com.marketai.backend.ai.datasource.util.SourceRateLimiter;
import com.marketai.backend.entity.Project;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("百度指数真实连接器")
class BaiduIndexConnectorTest {

    private static final String BASE_URL = "https://index.baidu.com";
    private static final String IDENTITY_PTBK = "0123456789-,.0123456789-,.";

    @Mock
    private HttpUtils httpUtils;

    @Mock
    private SourceRateLimiter rateLimiter;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private BaiduIndexConnector connector;

    @BeforeEach
    void setUp() {
        connector = new BaiduIndexConnector(httpUtils, objectMapper, rateLimiter);
    }

    @Test
    @DisplayName("没有 Cookie/Cipher-Text 时返回空降级结果，不再生成模拟数据")
    void shouldReturnDegradedWhenCredentialsMissing() {
        ProjectFetchResult result = connector.fetchForProjectResult(
                project("AI客服"), LocalDate.of(2026, 11, 29), LocalDate.of(2026, 12, 5), Map.of());

        assertThat(result.getPoints()).isEmpty();
        assertThat(result.getDegradedUnits()).isEqualTo(1);
        assertThat(result.getDegradedReason()).contains("未配置");
        verifyNoInteractions(httpUtils);
    }

    @Test
    @DisplayName("SearchApi + ptbk 解密后输出真实 search_volume 点")
    void shouldDecryptAndMapPoints() throws Exception {
        when(httpUtils.getJson(contains("/api/SearchApi/index"), anyMap())).thenReturn(json("""
                {"status":0,"data":{"uniqid":"uniq-1","userIndexes":[
                  {"all":{"data":"2026-12-04,123,2026-12-05,456"}}
                ]}}
                """));
        when(httpUtils.getJson(contains("/Interface/ptbk"), anyMap()))
                .thenReturn(json("{\"status\":0,\"data\":\"" + IDENTITY_PTBK + "\"}"));

        ProjectFetchResult result = connector.fetchForProjectResult(
                project("AI客服"), LocalDate.of(2026, 12, 4), LocalDate.of(2026, 12, 5),
                Map.of("baidu_cookie_secret", "BDUSS=abc", "baidu_cipher_token", "cipher"));

        assertThat(result.getDegradedUnits()).isZero();
        assertThat(result.getPoints()).hasSize(2);
        TrendDataPoint first = result.getPoints().get(0);
        assertThat(first.getSource()).isEqualTo("baidu_index");
        assertThat(first.getMetricType()).isEqualTo("search_volume");
        assertThat(first.getKeyword()).isEqualTo("AI客服");
        assertThat(first.getDataDate()).isEqualTo(LocalDate.of(2026, 12, 4));
        assertThat(first.getValue()).isEqualByComparingTo("123.00");
        assertThat(first.getConfidence()).isEqualByComparingTo("0.95");
        assertThat(result.getPoints().get(1).getValue()).isEqualByComparingTo("456.00");
    }

    @Test
    @DisplayName("BCUSS 值自动补全为 BDUSS Cookie，并发送 Cipher-Text")
    void shouldNormalizeCookieAndSendHeaders() throws Exception {
        when(httpUtils.getJson(contains("/api/SearchApi/index"), anyMap())).thenReturn(json("""
                {"status":0,"data":{"uniqid":"uniq-1","userIndexes":[{"all":{"data":"2026-12-05,1"}}]}}
                """));
        when(httpUtils.getJson(contains("/Interface/ptbk"), anyMap()))
                .thenReturn(json("{\"status\":0,\"data\":\"" + IDENTITY_PTBK + "\"}"));

        connector.fetchForProjectResult(project("AI客服"),
                LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 5),
                Map.of("baidu_cookie_secret", "abc", "baidu_cipher_token", "cipher-1"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> headers = ArgumentCaptor.forClass(Map.class);
        verify(httpUtils).getJson(contains("/api/SearchApi/index"), headers.capture());
        assertThat(headers.getValue().get("Cookie")).isEqualTo("BDUSS=abc");
        assertThat(headers.getValue().get("Cipher-Text")).isEqualTo("cipher-1");
        assertThat(headers.getValue().get("Referer")).isEqualTo(BASE_URL + "/");
    }

    @Test
    @DisplayName("接口返回未登录/限流状态时记为降级，不插入数据")
    void shouldDegradeWhenApiRejectsCredentials() throws Exception {
        when(httpUtils.getJson(contains("/api/SearchApi/index"), anyMap()))
                .thenReturn(json("{\"status\":10000,\"message\":\"not login\"}"));

        ProjectFetchResult result = connector.fetchForProjectResult(
                project("AI客服"), LocalDate.of(2026, 12, 4), LocalDate.of(2026, 12, 5),
                Map.of("baidu_cookie_secret", "BDUSS=abc", "baidu_cipher_token", "cipher"));

        assertThat(result.getPoints()).isEmpty();
        assertThat(result.getDegradedUnits()).isPositive();
    }

    @Test
    @DisplayName("健康检查缺少凭据时不发请求直接失败")
    void shouldFailHealthCheckWithoutCredentials() {
        assertThat(connector.healthCheck(Map.of())).isFalse();
        verify(httpUtils, never()).getJson(contains("/api/SearchApi/index"), anyMap());
    }

    @Test
    @DisplayName("健康检查在凭据有效时通过")
    void shouldPassHealthCheckWithCredentials() throws Exception {
        String today = LocalDate.now().toString();
        when(httpUtils.getJson(contains("/api/SearchApi/index"), anyMap())).thenReturn(json("""
                {"status":0,"data":{"uniqid":"uniq-1","userIndexes":[{"all":{"data":"%s,1"}}]}}
                """.formatted(today)));
        when(httpUtils.getJson(contains("/Interface/ptbk"), anyMap()))
                .thenReturn(json("{\"status\":0,\"data\":\"" + IDENTITY_PTBK + "\"}"));

        assertThat(connector.healthCheck(
                Map.of("baidu_cookie_secret", "BDUSS=abc", "baidu_cipher_token", "cipher"))).isTrue();
    }

    private Project project(String... keywords) {
        return Project.builder().id(107L).keywords(List.of(keywords)).build();
    }

    private JsonNode json(String value) throws Exception {
        return objectMapper.readTree(value);
    }
}
