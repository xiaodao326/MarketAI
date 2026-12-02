package com.marketai.backend.ai.datasource.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.impl.AppStoreReviewConnector;
import com.marketai.backend.ai.datasource.util.HttpUtils;
import com.marketai.backend.ai.datasource.util.RobotsTxtChecker;
import com.marketai.backend.ai.datasource.util.SentimentAnalyzer;
import com.marketai.backend.ai.datasource.util.SourceRateLimiter;
import com.marketai.backend.entity.CompetitorApp;
import com.marketai.backend.entity.Project;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * App Store 评论真实 RSS 集成测试。
 * <p>
 * 默认 {@code mvn test} 不会执行；手动运行：
 * {@code mvn test -Pintegration -Dtest=AppStoreReviewConnectorIntegrationTest}。
 * <p>
 * HTTP/限流/robots 使用真实实现，只有情感分析用 Mockito 固定为 0.75，避免依赖 LLM。
 * 若 RSS 返回 403、超时或 robots.txt 禁止，如实记录降级结果，不伪造成功。
 */
@Tag("integration")
@DisplayName("App Store 评论连接器真实 RSS 集成测试")
class AppStoreReviewConnectorIntegrationTest {

    private static final String WECHAT_APP_ID = "414478124";

    private static final Map<String, Object> CONFIG = Map.of(
            "base_url", "https://itunes.apple.com",
            "page_limit", 1,
            "max_reviews", 20,
            "rate_limit_per_minute", 30,
            "respect_robots_txt", true,
            "health_app_id", WECHAT_APP_ID);

    @Test
    @DisplayName("真实抓取微信 App Store 评论并记录结果与健康状态")
    void shouldFetchRealAppStoreReviewsAndRecordResult() {
        HttpUtils httpUtils = new HttpUtils(new ObjectMapper());
        // 情感分析固定返回 0.75，避免集成测试依赖真实 LLM
        SentimentAnalyzer sentimentAnalyzer = mock(SentimentAnalyzer.class);
        when(sentimentAnalyzer.analyze(anyList(), anyDouble())).thenReturn(new BigDecimal("0.75"));

        AppStoreReviewConnector connector = new AppStoreReviewConnector(
                httpUtils, new SourceRateLimiter(), new RobotsTxtChecker(httpUtils), sentimentAnalyzer);

        Project project = Project.builder()
                .competitorApps(List.of(new CompetitorApp("微信", WECHAT_APP_ID)))
                .build();

        try {
            List<TrendDataPoint> points = connector.fetchForProject(
                    project, LocalDate.now().minusDays(1), LocalDate.now(), CONFIG);
            if (points.isEmpty()) {
                System.out.println("[integration][app_store] 抓取返回空列表：robots 禁止或 RSS 降级，记录为降级结果");
            } else {
                // 每个竞品 app 固定输出 review_count + rating_avg + sentiment_score
                assertThat(points).hasSize(3);
                points.forEach(point -> System.out.printf(
                        "[integration][app_store] keyword=%s metric=%s value=%s date=%s raw=%s%n",
                        point.getKeyword(), point.getMetricType(), point.getValue(),
                        point.getDataDate(), point.getRawData()));
            }
        } catch (RuntimeException e) {
            System.out.printf("[integration][app_store] 抓取失败/降级：%s: %s%n",
                    e.getClass().getSimpleName(), e.getMessage());
        }

        boolean healthy = connector.healthCheck(CONFIG);
        System.out.println("[integration][app_store] healthCheck=" + healthy);
        // 真实公网接口不稳定，健康状态只记录不断言
    }
}
