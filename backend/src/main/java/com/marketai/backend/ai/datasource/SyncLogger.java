package com.marketai.backend.ai.datasource;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.marketai.backend.ai.datasource.event.SyncLogCreatedEvent;
import com.marketai.backend.entity.DataSyncLog;
import com.marketai.backend.mapper.DataSyncLogMapper;
import com.marketai.backend.mapper.TrendDataMapper;
import lombok.Builder;
import lombok.Getter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 数据源同步日志与统计。
 * 同步开始时仅记录上下文, 结束时一次性写入完整的 data_sync_logs 行。
 */
@Component
public class SyncLogger {

    private final DataSyncLogMapper logMapper;
    private final TrendDataMapper trendDataMapper;
    private final ApplicationEventPublisher publisher;

    @Autowired
    public SyncLogger(DataSyncLogMapper logMapper, TrendDataMapper trendDataMapper,
                      ApplicationEventPublisher publisher) {
        this.logMapper = logMapper;
        this.trendDataMapper = trendDataMapper;
        this.publisher = publisher;
    }

    /**
     * 兼容仅需落库与统计的调用场景, 不发布 WebSocket 推送事件。
     */
    public SyncLogger(DataSyncLogMapper logMapper, TrendDataMapper trendDataMapper) {
        this(logMapper, trendDataMapper, event -> { });
    }

    /**
     * 记录同步开始时间, 不落库。
     */
    public SyncContext start(Long sourceId, Long projectId, String syncType) {
        return new SyncContext(sourceId, projectId, syncType, LocalDateTime.now());
    }

    /**
     * 同步结束时写入一条完整日志, 状态为 success/failed/partial。
     */
    public void finish(SyncContext ctx, int records, String status, String errorMessage) {
        LocalDateTime completedAt = LocalDateTime.now();
        int durationMs = (int) Duration.between(ctx.getStartedAt(), completedAt).toMillis();

        DataSyncLog log = DataSyncLog.builder()
                .sourceId(ctx.getSourceId())
                .projectId(ctx.getProjectId())
                .syncType(ctx.getSyncType())
                .status(status)
                .recordsCount(records)
                .errorMessage(errorMessage)
                .durationMs(durationMs)
                .startedAt(ctx.getStartedAt())
                .completedAt(completedAt)
                .build();
        logMapper.insert(log);
        // 落库成功后发布事件, 由 SyncLogWebSocketHandler 推送给管理员连接
        publisher.publishEvent(new SyncLogCreatedEvent(log));
    }

    /**
     * 分页查询同步日志, 按开始时间倒序。
     * allowedProjectIds 为 null 表示不限制项目; 为空列表时直接返回空页, 避免生成 IN ()。
     */
    public Page<DataSyncLog> getRecentLogs(int page, int size, Long sourceId,
                                           Long projectId, String status,
                                           Collection<Long> allowedProjectIds) {
        if (allowedProjectIds != null && allowedProjectIds.isEmpty()) {
            Page<DataSyncLog> empty = new Page<>(page, size);
            empty.setRecords(List.of());
            empty.setTotal(0);
            return empty;
        }

        LambdaQueryWrapper<DataSyncLog> wrapper = new LambdaQueryWrapper<DataSyncLog>()
                .eq(sourceId != null, DataSyncLog::getSourceId, sourceId)
                .eq(projectId != null, DataSyncLog::getProjectId, projectId)
                .eq(status != null && !status.isBlank(), DataSyncLog::getStatus, status)
                .in(allowedProjectIds != null, DataSyncLog::getProjectId, allowedProjectIds)
                .orderByDesc(DataSyncLog::getStartedAt);

        return logMapper.selectPage(new Page<>(page, size), wrapper);
    }

    /**
     * 统计近 days 天某个数据源的同步情况; sourceId 为 null 时统计全部数据源。
     */
    public SourceStats getSourceStats(Long sourceId, int days) {
        // 近 days 天包含今天：起点为 days-1 天前的 0 点
        LocalDateTime windowStart = LocalDate.now().minusDays(days - 1).atStartOfDay();
        LambdaQueryWrapper<DataSyncLog> wrapper = new LambdaQueryWrapper<DataSyncLog>()
                .eq(sourceId != null, DataSyncLog::getSourceId, sourceId)
                .ge(DataSyncLog::getStartedAt, windowStart);
        List<DataSyncLog> logs = logMapper.selectList(wrapper);

        int total = logs.size();
        int success = 0;
        int failed = 0;
        int partial = 0;
        long records = 0;
        long durationSum = 0;
        for (DataSyncLog log : logs) {
            String logStatus = log.getStatus();
            if ("success".equals(logStatus)) {
                success++;
            } else if ("failed".equals(logStatus)) {
                failed++;
            } else if ("partial".equals(logStatus)) {
                partial++;
            }
            records += log.getRecordsCount() == null ? 0 : log.getRecordsCount();
            durationSum += log.getDurationMs() == null ? 0 : log.getDurationMs();
        }

        BigDecimal avgConfidence = trendDataMapper.selectAvgConfidence(
                sourceId, LocalDate.now().minusDays(days - 1));
        if (avgConfidence == null) {
            avgConfidence = BigDecimal.ZERO;
        }

        return SourceStats.builder()
                .total(total)
                .success(success)
                .failed(failed)
                .partial(partial)
                .records(records)
                .successRate(total == 0 ? 0.0 : (double) success / total)
                .avgDurationMs(total == 0 ? 0L : durationSum / total)
                .avgConfidence(avgConfidence)
                .build();
    }

    /**
     * 单次同步的开始上下文, 仅驻留内存。
     */
    @Getter
    public static class SyncContext {
        private final Long sourceId;
        private final Long projectId;
        private final String syncType;
        private final LocalDateTime startedAt;

        public SyncContext(Long sourceId, Long projectId, String syncType, LocalDateTime startedAt) {
            this.sourceId = sourceId;
            this.projectId = projectId;
            this.syncType = syncType;
            this.startedAt = startedAt;
        }
    }

    /**
     * 数据源同步统计结果。
     */
    @Getter
    @Builder
    public static class SourceStats {
        private final int total;
        private final int success;
        private final int failed;
        private final int partial;
        private final long records;
        private final double successRate;
        private final long avgDurationMs;
        private final BigDecimal avgConfidence;
    }
}
