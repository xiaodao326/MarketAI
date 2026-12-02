package com.marketai.backend.ai.datasource.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.impl.WeiboHotConnector;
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
 * 微博热搜真实接口集成测试。
 * <p>
 * 默认 {@code mvn test} 不会执行；手动运行：
 * {@code mvn test -Pintegration -Dtest=WeiboHotConnectorIntegrationTest}。
 * <p>
 * 微博接口可能返回 403、要求 Cookie/签名，或 robots.txt 禁止 AJAX 路径；
 * 这些情况如实记录降级结果，不强行断言成功。
 */
@Tag("integration")
@DisplayName("微博热搜连接器真实接口集成测试")
class WeiboHotConnectorIntegrationTest {

    private static final Map<String, Object> CONFIG = Map.of(
            "base_url", "https://weibo.com",
            "rate_limit_per_minute", 10,
            "respect_robots_txt", true);

    @Test
    @DisplayName("真实抓取微博热搜并记录结果与健康状态")
    void shouldFetchRealWeiboHotSearchAndRecordResult() {
        HttpUtils httpUtils = new HttpUtils(new ObjectMapper());
        WeiboHotConnector connector = new WeiboHotConnector(
                httpUtils, new SourceRateLimiter(), new RobotsTxtChecker(httpUtils));

        Project project = Project.builder()
                .keywords(List.of("科技", "AI"))
                .build();

        try {
            List<TrendDataPoint> points = connector.fetchForProject(
                    project, LocalDate.now().minusDays(1), LocalDate.now(), CONFIG);
            if (points.isEmpty()) {
                System.out.println("[integration][weibo] 抓取返回空列表：robots 禁止、403 或接口降级，记录为降级结果");
            } else {
                // 两个关键词各自固定输出 social_mentions + social_rank
                assertThat(points).hasSize(4);
                points.forEach(point -> System.out.printf(
                        "[integration][weibo] keyword=%s metric=%s value=%s rank/date=%s%n",
                        point.getKeyword(), point.getMetricType(), point.getValue(), point.getDataDate()));
            }
        } catch (RuntimeException e) {
            System.out.printf("[integration][weibo] 抓取失败/降级：%s: %s%n",
                    e.getClass().getSimpleName(), e.getMessage());
        }

        boolean healthy = connector.healthCheck(CONFIG);
        System.out.println("[integration][weibo] healthCheck=" + healthy);
        // 真实公网接口不稳定，健康状态只记录不断言
    }
}
