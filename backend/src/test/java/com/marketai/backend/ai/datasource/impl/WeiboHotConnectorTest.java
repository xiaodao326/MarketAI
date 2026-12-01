package com.marketai.backend.ai.datasource.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("微博热搜连接器单元测试")
class WeiboHotConnectorTest {

    @Test
    @DisplayName("所有日期请求失败时抛出异常，而不是静默返回空结果")
    void shouldThrowWhenAllDaysFail() {
        StubConnector connector = new StubConnector(null, new IllegalStateException("404: 快照不存在"));

        assertThatThrownBy(() -> connector.fetch("AI客服",
                LocalDate.of(2026, 11, 28), LocalDate.of(2026, 11, 30), Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("全部请求失败");
        assertThat(connector.getRequestedUrls()).hasSize(3);
    }

    @Test
    @DisplayName("全部日期成功但没有关键词命中时正常返回 0 值记录")
    void shouldReturnZeroValuePointsWhenNoKeywordMatched() {
        StubConnector connector = new StubConnector("[]", null);

        List<TrendDataPoint> points = connector.fetch("AI客服",
                LocalDate.of(2026, 11, 28), LocalDate.of(2026, 11, 30), Map.of());

        assertThat(points).hasSize(3);
        assertThat(points).allSatisfy(point -> assertThat(point.getValue()).isEqualByComparingTo("0"));
    }

    @Test
    @DisplayName("部分日期失败时保留成功日期的数据")
    void shouldKeepSuccessfulDaysWhenSomeFail() {
        StubConnector connector = new StubConnector("[{\"title\":\"AI客服上线\",\"hot\":88}]", null);
        connector.failOnDate(LocalDate.of(2026, 11, 28));

        List<TrendDataPoint> points = connector.fetch("AI客服",
                LocalDate.of(2026, 11, 28), LocalDate.of(2026, 11, 29), Map.of());

        assertThat(points).hasSize(1);
        assertThat(points.get(0).getDataDate()).isEqualTo(LocalDate.of(2026, 11, 29));
        assertThat(points.get(0).getValue()).isEqualByComparingTo("88");
    }

    @Test
    @DisplayName("base_url 缺少结尾斜杠时自动补齐，不拼接出畸形 URL")
    void shouldNormalizeBaseUrlTrailingSlash() {
        StubConnector connector = new StubConnector("[]", null);

        connector.fetch("AI客服", LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 30),
                Map.of("base_url", "https://example.com/raw"));

        assertThat(connector.getRequestedUrls())
                .containsExactly("https://example.com/raw/2026-11-30.json");
    }

    @Test
    @DisplayName("结束日期早于开始日期时不请求也不抛异常")
    void shouldDoNothingWhenDateRangeEmpty() {
        StubConnector connector = new StubConnector("[]", null);

        assertThatCode(() -> assertThat(connector.fetch("AI客服",
                LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 28), Map.of())).isEmpty())
                .doesNotThrowAnyException();
        assertThat(connector.getRequestedUrls()).isEmpty();
    }

    /**
     * 用可替换的 HTTP 获取逻辑隔离网络，专注于按日聚合与失败判定。
     */
    private static class StubConnector extends WeiboHotConnector {

        private final List<String> requestedUrls = new ArrayList<>();
        private final String body;
        private final Exception failure;
        private LocalDate failOnDate;

        StubConnector(String body, Exception failure) {
            super(new ObjectMapper());
            this.body = body;
            this.failure = failure;
        }

        void failOnDate(LocalDate date) {
            this.failOnDate = date;
        }

        List<String> getRequestedUrls() {
            return requestedUrls;
        }

        @Override
        String fetchWithRetry(String url) throws Exception {
            requestedUrls.add(url);
            if (failOnDate != null && url.contains(failOnDate.toString())) {
                throw new IllegalStateException("404: 快照不存在 " + url);
            }
            if (failure != null) {
                throw failure;
            }
            return body;
        }
    }
}
