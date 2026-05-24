package com.marketai.backend.ai.datasource;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.marketai.backend.entity.DataSyncLog;
import com.marketai.backend.mapper.DataSyncLogMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 同步日志写入与查询
 * 开始时 begin() 返回一个 SyncLogContext, 结束时 finish() 写入完整记录
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SyncLogger {

    private final DataSyncLogMapper logMapper;

    public SyncLogContext begin(Long sourceId, Long projectId, String syncType) {
        return new SyncLogContext(sourceId, projectId, syncType, LocalDateTime.now());
    }

    public void finishSuccess(SyncLogContext ctx, int recordsCount) {
        write(ctx, "success", recordsCount, null);
    }

    public void finishFailed(SyncLogContext ctx, String errorMessage) {
        write(ctx, "failed", 0, errorMessage);
    }

    public void finishPartial(SyncLogContext ctx, int recordsCount, String errorMessage) {
        write(ctx, "partial", recordsCount, errorMessage);
    }

    private void write(SyncLogContext ctx, String status, int records, String error) {
        LocalDateTime now = LocalDateTime.now();
        DataSyncLog entry = DataSyncLog.builder()
                .sourceId(ctx.sourceId)
                .projectId(ctx.projectId)
                .syncType(ctx.syncType)
                .status(status)
                .recordsCount(records)
                .errorMessage(error == null ? null : truncate(error, 2000))
                .durationMs((int) Duration.between(ctx.startedAt, now).toMillis())
                .startedAt(ctx.startedAt)
                .completedAt(now)
                .build();
        try {
            logMapper.insert(entry);
        } catch (Exception e) {
            log.error("[SyncLogger] 写入失败: source={}, err={}", ctx.sourceId, e.getMessage());
        }
    }

    public IPage<DataSyncLog> getRecentLogs(Long sourceId, int page, int size) {
        LambdaQueryWrapper<DataSyncLog> q = new LambdaQueryWrapper<DataSyncLog>()
                .orderByDesc(DataSyncLog::getStartedAt);
        if (sourceId != null) q.eq(DataSyncLog::getSourceId, sourceId);
        return logMapper.selectPage(new Page<>(page, size), q);
    }

    public List<Map<String, Object>> getSourceStats(int days) {
        LocalDateTime since = LocalDateTime.now().minusDays(days);
        return logMapper.statsBySourceSince(since);
    }

    private String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    /** 单次同步上下文, 由 SyncLogger.begin() 创建 */
    public record SyncLogContext(Long sourceId, Long projectId, String syncType, LocalDateTime startedAt) {}
}
