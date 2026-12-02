package com.marketai.backend.ai.datasource.util;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("RobotsTxtChecker 单元测试")
@ExtendWith(MockitoExtension.class)
class RobotsTxtCheckerTest {

    private static final String UA = "Mozilla/5.0 Test";
    private static final String ROBOTS_URL = "https://example.com/robots.txt";
    private static final String ROBOTS = """
            User-agent: *
            Disallow: /private
            Allow: /private/public
            """;

    @Mock
    private HttpUtils httpUtils;

    private RobotsTxtChecker checker;

    @BeforeEach
    void setUp() {
        checker = new RobotsTxtChecker(httpUtils);
    }

    @Test
    @DisplayName("最长路径匹配: Allow 覆盖 Disallow, 同 host 只抓取一次")
    void shouldUseLongestMatchingRule() {
        when(httpUtils.get(eq(ROBOTS_URL), anyMap())).thenReturn(ROBOTS);

        assertThat(checker.isAllowed("https://example.com/private/x", UA, true)).isFalse();
        assertThat(checker.isAllowed("https://example.com/private/public/x", UA, true)).isTrue();

        // 规则缓存命中, robots.txt 只请求一次
        verify(httpUtils, times(1)).get(eq(ROBOTS_URL), anyMap());
    }

    @Test
    @DisplayName("robots.txt 获取失败时默认允许")
    void shouldAllowWhenRobotsFetchFails() {
        when(httpUtils.get(eq(ROBOTS_URL), anyMap()))
                .thenThrow(new DataSourceHttpException(404, "HTTP 404: " + ROBOTS_URL));

        assertThat(checker.isAllowed("https://example.com/private/x", UA, true)).isTrue();
    }

    @Test
    @DisplayName("enabled=false 时直接允许且不发起请求")
    void shouldAllowWithoutHttpWhenDisabled() {
        assertThat(checker.isAllowed("https://example.com/private/x", UA, false)).isTrue();

        verifyNoInteractions(httpUtils);
    }

    @Test
    @DisplayName("没有匹配规则时允许")
    void shouldAllowWhenNoRuleMatches() {
        when(httpUtils.get(eq(ROBOTS_URL), anyMap())).thenReturn(ROBOTS);

        assertThat(checker.isAllowed("https://example.com/public/x", UA, true)).isTrue();
    }
}
