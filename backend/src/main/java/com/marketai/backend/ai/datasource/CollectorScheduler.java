package com.marketai.backend.ai.datasource;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.marketai.backend.ai.datasource.health.HealthChecker;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.mapper.DataSourceMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 采集调度器
 * - 每 60 秒 tick 一次, 查询所有启用的数据源并逐个判断是否到期
 * - 到期判断: 从未同步立即到期; 否则按「基础间隔 × 2^降频档位」计算, 上限 24 小时
 * - 单个数据源异常只记日志, 不影响其它数据源
 */
@Slf4j
@Component
public class CollectorScheduler {

    /** 有效同步间隔上限(小时) */
    private static final int MAX_INTERVAL_HOURS = 24;

    private final DataSourceMapper dataSourceMapper;
    private final CollectorService collectorService;
    private final HealthChecker healthChecker;

    public CollectorScheduler(DataSourceMapper dataSourceMapper,
                              CollectorService collectorService,
                              HealthChecker healthChecker) {
        this.dataSourceMapper = dataSourceMapper;
        this.collectorService = collectorService;
        this.healthChecker = healthChecker;
    }

    /**
     * 查询所有启用的数据源, 逐个判断到期并触发异步采集。
     */
    @Scheduled(fixedDelay = 60_000)
    public void syncDueSources() {
        List<DataSourceInfo> sources;
        try {
            sources = dataSourceMapper.selectList(new LambdaQueryWrapper<DataSourceInfo>()
                    .eq(DataSourceInfo::getEnabled, true));
        } catch (Exception e) {
            log.error("[调度] 查询启用数据源失败, 跳过本轮", e);
            return;
        }
        if (sources == null || sources.isEmpty()) {
            return;
        }

        LocalDateTime now = LocalDateTime.now();
        for (DataSourceInfo source : sources) {
            try {
                if (!isDue(source, now)) {
                    continue;
                }
                if (collectorService.triggerSourceAsync(source.getCode(), "scheduled")) {
                    log.info("[调度] 已触发数据源采集: code={}", source.getCode());
                }
            } catch (Exception e) {
                // 单个数据源异常不影响后续数据源
                log.error("[调度] 数据源调度异常: code={}", source.getCode(), e);
            }
        }
    }

    /**
     * 判断数据源是否到期: 从未同步立即到期; 否则距上次同步超过有效间隔即到期。
     *
     * <p>同步间隔为空或 {@code <= 0} 表示仅手动同步, 定时调度永不到期。
     * 有效间隔 = min(24, max(1, syncIntervalHours) × 2^降频档位)。</p>
     */
    boolean isDue(DataSourceInfo source, LocalDateTime now) {
        Integer intervalHours = source.getSyncIntervalHours();
        if (intervalHours == null || intervalHours <= 0) {
            return false;
        }
        LocalDateTime lastSyncAt = source.getLastSyncAt();
        if (lastSyncAt == null) {
            return true;
        }
        int baseHours = Math.max(1, intervalHours);
        int effectiveHours = Math.min(MAX_INTERVAL_HOURS,
                baseHours * (1 << healthChecker.getBackoffTier(source.getId())));
        return !lastSyncAt.plusHours(effectiveHours).isAfter(now);
    }
}
