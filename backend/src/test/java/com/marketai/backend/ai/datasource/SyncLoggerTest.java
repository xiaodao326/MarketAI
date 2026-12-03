package com.marketai.backend.ai.datasource;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.marketai.backend.ai.datasource.event.SyncLogCreatedEvent;
import com.marketai.backend.entity.DataSyncLog;
import com.marketai.backend.mapper.DataSyncLogMapper;
import com.marketai.backend.mapper.TrendDataMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("数据源同步日志与统计单元测试")
@ExtendWith(MockitoExtension.class)
class SyncLoggerTest {

    @Mock
    private DataSyncLogMapper logMapper;

    @Mock
    private TrendDataMapper trendDataMapper;

    @Mock
    private ApplicationEventPublisher publisher;

    private SyncLogger logger;

    @BeforeEach
    void setUp() {
        logger = new SyncLogger(logMapper, trendDataMapper, publisher);
    }

    @Test
    @DisplayName("同步结束时写入一条完整日志")
    void shouldWriteCompletedLog() {
        SyncLogger.SyncContext ctx = logger.start(7L, 100L, "manual");
        logger.finish(ctx, 12, "success", null);

        ArgumentCaptor<DataSyncLog> captor = ArgumentCaptor.forClass(DataSyncLog.class);
        verify(logMapper).insert(captor.capture());
        DataSyncLog log = captor.getValue();
        assertThat(log.getSourceId()).isEqualTo(7L);
        assertThat(log.getProjectId()).isEqualTo(100L);
        assertThat(log.getSyncType()).isEqualTo("manual");
        assertThat(log.getStatus()).isEqualTo("success");
        assertThat(log.getRecordsCount()).isEqualTo(12);
        assertThat(log.getDurationMs()).isGreaterThanOrEqualTo(0);
        assertThat(log.getStartedAt()).isNotNull();
        assertThat(log.getCompletedAt()).isNotNull();
        assertThat(log.getErrorMessage()).isNull();
    }

    @Test
    @DisplayName("写库成功后发布同步日志事件，事件携带已落库的日志")
    void shouldPublishSyncLogCreatedEventAfterInsert() {
        doAnswer(invocation -> {
            DataSyncLog inserted = invocation.getArgument(0);
            inserted.setId(101L);
            return 1;
        }).when(logMapper).insert(any(DataSyncLog.class));

        SyncLogger.SyncContext ctx = logger.start(7L, 100L, "manual");
        logger.finish(ctx, 12, "success", null);

        ArgumentCaptor<SyncLogCreatedEvent> captor = ArgumentCaptor.forClass(SyncLogCreatedEvent.class);
        verify(publisher).publishEvent(captor.capture());
        DataSyncLog published = captor.getValue().getLog();
        assertThat(published.getId()).isEqualTo(101L);
        assertThat(published.getSourceId()).isEqualTo(7L);
        assertThat(published.getProjectId()).isEqualTo(100L);
        assertThat(published.getSyncType()).isEqualTo("manual");
        assertThat(published.getStatus()).isEqualTo("success");
        assertThat(published.getRecordsCount()).isEqualTo(12);
    }

    @Test
    @DisplayName("按状态聚合同步统计")
    void shouldAggregateStats() {
        when(logMapper.selectList(any())).thenReturn(List.of(
                DataSyncLog.builder().status("success").recordsCount(10).durationMs(100).build(),
                DataSyncLog.builder().status("partial").recordsCount(5).durationMs(200).build(),
                DataSyncLog.builder().status("failed").recordsCount(2).durationMs(300).build()
        ));
        when(trendDataMapper.selectAvgConfidence(eq(7L), any(LocalDate.class)))
                .thenReturn(new BigDecimal("0.80"));

        SyncLogger.SourceStats stats = logger.getSourceStats(7L, 7);

        assertThat(stats.getTotal()).isEqualTo(3);
        assertThat(stats.getSuccess()).isEqualTo(1);
        assertThat(stats.getFailed()).isEqualTo(1);
        assertThat(stats.getPartial()).isEqualTo(1);
        assertThat(stats.getRecords()).isEqualTo(17L);
        assertThat(stats.getSuccessRate()).isCloseTo(1.0 / 3.0, within(1e-9));
        assertThat(stats.getAvgDurationMs()).isEqualTo(200L);
        assertThat(stats.getAvgConfidence()).isEqualByComparingTo("0.80");

        // 7 天窗口包含今天：起点应为 6 天前
        ArgumentCaptor<LocalDate> dateCaptor = ArgumentCaptor.forClass(LocalDate.class);
        verify(trendDataMapper).selectAvgConfidence(eq(7L), dateCaptor.capture());
        assertThat(dateCaptor.getValue()).isEqualTo(LocalDate.now().minusDays(6));
    }

    @Test
    @DisplayName("平均可信度为空时返回 0")
    void shouldFallbackAvgConfidenceToZero() {
        when(logMapper.selectList(any())).thenReturn(List.of());
        when(trendDataMapper.selectAvgConfidence(eq(7L), any(LocalDate.class))).thenReturn(null);

        SyncLogger.SourceStats stats = logger.getSourceStats(7L, 7);

        assertThat(stats.getTotal()).isZero();
        assertThat(stats.getSuccessRate()).isZero();
        assertThat(stats.getAvgDurationMs()).isZero();
        assertThat(stats.getAvgConfidence()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("允许项目列表为空时直接返回空页，不生成 IN ()")
    void shouldReturnEmptyPageWhenAllowedProjectsEmpty() {
        Page<DataSyncLog> result = logger.getRecentLogs(1, 10, null, null, null, List.of());

        assertThat(result.getRecords()).isEmpty();
        assertThat(result.getTotal()).isZero();
        verify(logMapper, never()).selectPage(any(), any());
    }

    @Test
    @DisplayName("允许项目列表非空时按项目过滤分页查询")
    void shouldFilterByAllowedProjects() {
        Page<DataSyncLog> paged = new Page<>(1, 10, 2);
        paged.setRecords(List.of(
                DataSyncLog.builder().sourceId(7L).projectId(100L).build(),
                DataSyncLog.builder().sourceId(7L).projectId(200L).build()
        ));
        when(logMapper.selectPage(any(), any())).thenReturn(paged);

        Page<DataSyncLog> result = logger.getRecentLogs(1, 10, 7L, null, "success", List.of(100L, 200L));

        assertThat(result).isSameAs(paged);
        assertThat(result.getRecords()).hasSize(2);
        verify(logMapper).selectPage(any(), any());
    }
}
