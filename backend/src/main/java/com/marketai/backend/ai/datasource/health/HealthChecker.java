package com.marketai.backend.ai.datasource.health;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.marketai.backend.ai.datasource.DataSourceManagementService;
import com.marketai.backend.ai.datasource.dto.ResolvedSource;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.mapper.DataSourceMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 数据源健康检查器。
 *
 * <p>定时检查所有启用的数据源，把结果写入 {@code data_sources.status} 与
 * {@code last_health_check_at}；连续失败次数保存在内存中，供调度器计算降频档位
 * （档位越大，同步间隔应越长）。</p>
 */
@Slf4j
@Component
public class HealthChecker {

    /** 连续失败达到该次数后判定为 error。 */
    private static final int ERROR_FAILURE_THRESHOLD = 3;

    private final DataSourceMapper dataSourceMapper;
    private final DataSourceManagementService managementService;

    /** 数据源 ID → 连续失败次数。 */
    private final Map<Long, AtomicInteger> failureCounts = new ConcurrentHashMap<>();

    public HealthChecker(DataSourceMapper dataSourceMapper, DataSourceManagementService managementService) {
        this.dataSourceMapper = dataSourceMapper;
        this.managementService = managementService;
    }

    /**
     * 检查全部启用的数据源，单个数据源异常不影响其它数据源。
     */
    @Scheduled(fixedRateString = "${marketai.datasource.health-check-interval-ms:300000}")
    public void checkAll() {
        List<DataSourceInfo> sources;
        try {
            sources = dataSourceMapper.selectList(new LambdaQueryWrapper<DataSourceInfo>()
                    .eq(DataSourceInfo::getEnabled, true));
        } catch (Exception e) {
            log.error("查询数据源列表失败，跳过本轮健康检查", e);
            return;
        }
        if (sources == null || sources.isEmpty()) {
            return;
        }

        for (DataSourceInfo source : sources) {
            // 以 enabled 字段为准再做一次防御，避免查询条件与数据不一致
            if (!Boolean.TRUE.equals(source.getEnabled())) {
                continue;
            }
            try {
                checkOne(source);
            } catch (Exception e) {
                log.error("数据源 {} 健康检查状态写入失败", source.getCode(), e);
            }
        }
    }

    /**
     * 检查单个数据源并落库；连接器缺失、健康检查返回 false 或抛异常均视为失败。
     *
     * <p>连接器缺失属于永久配置错误，本次检查直接标记 error；连接器存在但健康检查
     * 失败/异常则按连续失败次数渐进升级（1-2 次 warning，≥3 次 error）。</p>
     */
    private void checkOne(DataSourceInfo source) {
        Long sourceId = source.getId();
        String code = source.getCode();

        boolean healthy;
        boolean connectorMissing = false;
        try {
            // 与 test() 语义一致：解析全局有效配置后调用带配置的健康检查
            Optional<ResolvedSource> resolved = managementService.resolve(code, null);
            if (resolved.isEmpty() || resolved.get().getConnector() == null) {
                log.warn("数据源 {} 未找到连接器或配置，判定为不可用", code);
                connectorMissing = true;
                healthy = false;
            } else {
                healthy = resolved.get().getConnector().healthCheck(resolved.get().getConfig());
            }
        } catch (Exception e) {
            log.warn("数据源 {} 健康检查异常，判定为不可用", code, e);
            healthy = false;
        }

        String status;
        if (healthy) {
            recordSuccess(sourceId);
            status = DataSourceInfo.STATUS_HEALTHY;
        } else {
            recordFailure(sourceId);
            status = connectorMissing || getFailureCount(sourceId) >= ERROR_FAILURE_THRESHOLD
                    ? DataSourceInfo.STATUS_ERROR
                    : DataSourceInfo.STATUS_WARNING;
        }

        // 只更新状态与检查时间，避免覆盖数据源配置等其它字段
        DataSourceInfo update = DataSourceInfo.builder()
                .id(sourceId)
                .status(status)
                .lastHealthCheckAt(LocalDateTime.now())
                .build();
        dataSourceMapper.updateById(update);
    }

    /**
     * 记录一次失败，累加连续失败次数。
     */
    public void recordFailure(Long sourceId) {
        failureCounts.computeIfAbsent(sourceId, id -> new AtomicInteger()).incrementAndGet();
    }

    /**
     * 记录一次成功，清零连续失败次数。
     */
    public void recordSuccess(Long sourceId) {
        failureCounts.remove(sourceId);
    }

    /**
     * 获取当前连续失败次数。
     */
    public int getFailureCount(Long sourceId) {
        AtomicInteger count = failureCounts.get(sourceId);
        return count == null ? 0 : count.get();
    }

    /**
     * 获取降频档位：失败次数每满 3 次升一档，最高 2 档。
     */
    public int getBackoffTier(Long sourceId) {
        return Math.min(getFailureCount(sourceId) / ERROR_FAILURE_THRESHOLD, 2);
    }
}
