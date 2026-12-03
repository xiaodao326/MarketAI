package com.marketai.backend.ai.datasource;

import com.marketai.backend.ai.datasource.health.HealthChecker;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.mapper.DataSourceMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("数据源采集调度器单元测试")
@ExtendWith(MockitoExtension.class)
class CollectorSchedulerTest {

    @Mock
    private DataSourceMapper dataSourceMapper;

    @Mock
    private CollectorService collectorService;

    @Mock
    private HealthChecker healthChecker;

    private CollectorScheduler newScheduler() {
        return new CollectorScheduler(dataSourceMapper, collectorService, healthChecker);
    }

    @Test
    @DisplayName("从未同步过的数据源立即到期")
    void shouldBeDueWhenNeverSynced() {
        assertThat(newScheduler().isDue(source(null, 6), LocalDateTime.now())).isTrue();
    }

    @Test
    @DisplayName("未到同步间隔不到期")
    void shouldNotBeDueBeforeInterval() {
        assertThat(newScheduler().isDue(source(now().minusHours(1), 6), now())).isFalse();
    }

    @Test
    @DisplayName("超过同步间隔后到期")
    void shouldBeDueAfterInterval() {
        assertThat(newScheduler().isDue(source(now().minusHours(7), 6), now())).isTrue();
    }

    @Test
    @DisplayName("同步间隔为 0 表示仅手动，即使从未同步也不到期")
    void shouldNeverBeDueForManualInterval() {
        CollectorScheduler scheduler = newScheduler();
        assertThat(scheduler.isDue(source(null, 0), now())).isFalse();
        assertThat(scheduler.isDue(source(now().minusDays(30), 0), now())).isFalse();
    }

    @Test
    @DisplayName("同步间隔为 null 时按仅手动处理，不到期")
    void shouldNeverBeDueForNullInterval() {
        DataSourceInfo source = source(null, 6);
        source.setSyncIntervalHours(null);

        assertThat(newScheduler().isDue(source, now())).isFalse();
    }

    @Test
    @DisplayName("降频档位 1 使间隔翻倍为 12 小时")
    void shouldApplyBackoffTier() {
        when(healthChecker.getBackoffTier(1L)).thenReturn(1); // 6h * 2 = 12h
        CollectorScheduler scheduler = newScheduler();
        assertThat(scheduler.isDue(source(now().minusHours(7), 6), now())).isFalse();
        assertThat(scheduler.isDue(source(now().minusHours(13), 6), now())).isTrue();
    }

    @Test
    @DisplayName("到期的数据源触发 scheduled 同步")
    void shouldTriggerDueSources() {
        DataSourceInfo dueSource = source(null, 6);
        when(dataSourceMapper.selectList(any())).thenReturn(List.of(dueSource));
        when(collectorService.triggerSourceAsync("weibo", "scheduled")).thenReturn(true);

        newScheduler().syncDueSources();

        verify(collectorService).triggerSourceAsync("weibo", "scheduled");
    }

    /** 构造一个数据源行；lastSyncAt 可为空表示从未同步。 */
    private static DataSourceInfo source(LocalDateTime lastSyncAt, int intervalHours) {
        return DataSourceInfo.builder()
                .id(1L)
                .code("weibo")
                .enabled(true)
                .syncIntervalHours(intervalHours)
                .lastSyncAt(lastSyncAt)
                .build();
    }

    private static LocalDateTime now() {
        return LocalDateTime.now();
    }
}
