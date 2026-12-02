package com.marketai.backend.ai.datasource.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.impl.ZhihuTrendConnector;
import com.marketai.backend.ai.datasource.util.HttpUtils;
import com.marketai.backend.ai.datasource.util.RobotsTxtChecker;
import com.marketai.backend.ai.datasource.util.SourceRateLimiter;
import com.marketai.backend.entity.Project;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 知乎热榜真实接口集成测试。
 * <p>
 * 默认 {@code mvn test} 不会执行；手动运行：
 * {@code mvn test -Pintegration -Dtest=ZhihuTrendConnectorIntegrationTest}。
 * <p>
 * 知乎接口可能返回 403、要求 Cookie/签名，或 robots.txt 禁止热榜路径；
 * 这些情况如实记录降级结果，不强行断言成功。
 */
@Tag("integration")
@DisplayName("知乎热榜连接器真实接口集成测试")
class ZhihuTrendConnectorIntegrationTest {

    private static final Map<String, Object> CONFIG = Map.of(
            "base_url", "https://www.zhihu.com",
            "limit", 50,
            "rate_limit_per_minute", 20,
            "respect_robots_txt", true);

    @Test
    @DisplayName("真实抓取知乎热榜并记录结果与健康状态")
    void shouldFetchRealZhihuHotListAndRecordResult() {
        HttpUtils httpUtils = new HttpUtils(new ObjectMapper());
        ZhihuTrendConnector connector = new ZhihuTrendConnector(
                httpUtils, new SourceRateLimiter(), new RobotsTxtChecker(httpUtils));

        Project project = Project.builder()
                .keywords(List.of("AI", "科技"))
                .build();

        try {
            List<TrendDataPoint> points = connector.fetchForProject(
                    project, LocalDate.now().minusDays(1), LocalDate.now(), CONFIG);
            if (points.isEmpty()) {
                System.out.println("[integration][zhihu] 抓取返回空列表：robots 禁止、403 或接口降级，记录为降级结果");
            } else {
                // 两个关键词各自固定输出 social_mentions + social_rank
                assertThat(points).hasSize(4);
                points.forEach(point -> System.out.printf(
                        "[integration][zhihu] keyword=%s metric=%s value=%s date=%s%n",
                        point.getKeyword(), point.getMetricType(), point.getValue(), point.getDataDate()));
            }
        } catch (RuntimeException e) {
            System.out.printf("[integration][zhihu] 抓取失败/降级：%s: %s%n",
                    e.getClass().getSimpleName(), e.getMessage());
        }

        boolean healthy = connector.healthCheck(CONFIG);
        System.out.println("[integration][zhihu] healthCheck=" + healthy);
        // 真实公网接口不稳定，健康状态只记录不断言
    }
}
