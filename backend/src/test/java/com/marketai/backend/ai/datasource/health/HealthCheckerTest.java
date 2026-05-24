package com.marketai.backend.ai.datasource.health;

import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.registry.DataSourceConfig;
import com.marketai.backend.ai.datasource.registry.DataSourceRegistry;
import com.marketai.backend.entity.DataSource;
import com.marketai.backend.mapper.DataSourceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("HealthChecker 单元测试")
class HealthCheckerTest {

    @Mock private DataSourceRegistry registry;
    @Mock private DataSourceMapper mapper;

    private DataSourceConfig config;
    private HealthChecker checker;

    static class StubConnector implements DataSourceConnector {
        private final boolean healthy;
        StubConnector(boolean h) { this.healthy = h; }
        @Override public String getSourceName() { return "stub"; }
        @Override public List<TrendDataPoint> fetch(String k, LocalDate s, LocalDate e) { return List.of(); }
        @Override public boolean healthCheck() { return healthy; }
    }

    @BeforeEach
    void setup() {
        config = new DataSourceConfig();
        config.getHealth().setFailureThreshold(3);
        config.getHealth().setDegradedIntervalHours(24);
        checker = new HealthChecker(registry, mapper, config);
        ReflectionTestUtils.setField(checker, "enabled", true);
    }

    @Test
    @DisplayName("健康时: status=healthy, 失败计数清零")
    void healthy_resetsFailures() {
        DataSource ds = baseDs(2);
        when(registry.getConnector("stub")).thenReturn(Optional.of(new StubConnector(true)));

        boolean ok = checker.checkOne(ds);

        assertThat(ok).isTrue();
        assertThat(ds.getStatus()).isEqualTo("healthy");
        assertThat(ds.getConsecutiveFailures()).isZero();
        verify(mapper).updateById(ds);
    }

    @Test
    @DisplayName("失败次数未达阈值: status=warning, 计数 +1")
    void failure_belowThreshold_marksWarning() {
        DataSource ds = baseDs(1);
        when(registry.getConnector("stub")).thenReturn(Optional.of(new StubConnector(false)));

        checker.checkOne(ds);

        assertThat(ds.getStatus()).isEqualTo("warning");
        assertThat(ds.getConsecutiveFailures()).isEqualTo(2);
    }

    @Test
    @DisplayName("失败次数 >= 阈值: status=error 并降频")
    void failure_atThreshold_marksErrorAndDegrades() {
        DataSource ds = baseDs(2);
        ds.setSyncIntervalHours(6);
        when(registry.getConnector("stub")).thenReturn(Optional.of(new StubConnector(false)));

        checker.checkOne(ds);

        assertThat(ds.getStatus()).isEqualTo("error");
        assertThat(ds.getConsecutiveFailures()).isEqualTo(3);
        assertThat(ds.getSyncIntervalHours()).isEqualTo(24); // 降频到 24h
    }

    @Test
    @DisplayName("Connector 缺失返回 false 且不更新 status")
    void missingConnector_returnsFalse() {
        DataSource ds = baseDs(0);
        when(registry.getConnector("stub")).thenReturn(Optional.empty());

        boolean ok = checker.checkOne(ds);

        assertThat(ok).isFalse();
        // 未走到 update 分支
        verify(mapper, never()).updateById(any());
    }

    private DataSource baseDs(int previousFailures) {
        return DataSource.builder()
                .id(1L).code("stub").name("Stub").category("search")
                .enabled(true).syncIntervalHours(6)
                .status("healthy").consecutiveFailures(previousFailures)
                .build();
    }
}
