package com.marketai.backend.ai.datasource.health;

import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.crypto.ConfigSecurityHelper;
import com.marketai.backend.ai.datasource.registry.DataSourceConfig;
import com.marketai.backend.ai.datasource.registry.DataSourceRegistry;
import com.marketai.backend.entity.DataSource;
import com.marketai.backend.mapper.DataSourceMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Objects;

/**
 * 数据源健康检查器
 *
 * 调度: 每 marketai.datasource.health.interval-ms (默认 5 分钟) 跑一轮
 * 逻辑:
 *   1. 仅检查 enabled=true 的数据源
 *   2. 调用 Connector.healthCheck(decryptedConfig):
 *      - true  -> status=healthy, consecutive_failures=0
 *      - false -> consecutive_failures+1, 达到阈值后 status=error 并将 sync_interval_hours 降到降频值
 *   3. 状态变化时 INFO 日志, 进入 error 时 WARN 日志
 *
 * 拒绝模式: 单源异常不阻断其他源
 */
@Slf4j
@Component
public class HealthChecker {

    private final DataSourceRegistry registry;
    private final DataSourceMapper dataSourceMapper;
    private final DataSourceConfig config;
    private final ConfigSecurityHelper security;

    @Value("${marketai.datasource.health.enabled:true}")
    private boolean enabled;

    @Autowired
    public HealthChecker(DataSourceRegistry registry,
                         DataSourceMapper dataSourceMapper,
                         DataSourceConfig config,
                         ConfigSecurityHelper security) {
        this.registry = registry;
        this.dataSourceMapper = dataSourceMapper;
        this.config = config;
        this.security = security;
    }

    /** 兼容既有 3 参单元测试构造 */
    public HealthChecker(DataSourceRegistry registry,
                         DataSourceMapper dataSourceMapper,
                         DataSourceConfig config) {
        this(registry, dataSourceMapper, config, null);
    }

    @Scheduled(fixedDelayString = "${marketai.datasource.health.interval-ms:300000}",
               initialDelayString = "${marketai.datasource.health.interval-ms:300000}")
    public void runAll() {
        if (!enabled) return;
        int total = 0, ok = 0, fail = 0;
        for (DataSource ds : registry.getAllMeta()) {
            if (!Boolean.TRUE.equals(ds.getEnabled())) continue;
            total++;
            try {
                boolean healthy = checkOne(ds);
                if (healthy) ok++; else fail++;
            } catch (Exception e) {
                fail++;
                log.error("[健康检查] 异常: code={}, err={}", ds.getCode(), e.getMessage(), e);
            }
        }
        log.debug("[健康检查] 完成: total={}, ok={}, fail={}", total, ok, fail);
    }

    /** 单次检查并写回 DB, 返回 connector 报告的健康状态 (true=健康) */
    public boolean checkOne(DataSource ds) {
        DataSourceConnector connector = registry.getConnector(ds.getCode()).orElse(null);
        if (connector == null) {
            log.warn("[健康检查] 未找到 Connector 实现: code={}", ds.getCode());
            return false;
        }
        boolean healthy = false;
        try {
            Map<String, Object> runtimeConfig = (security != null && ds.getConfig() != null)
                    ? security.decryptSensitive(ds.getConfig())
                    : Map.of();
            healthy = connector.healthCheck(runtimeConfig);
        } catch (Exception e) {
            log.warn("[健康检查] {} 抛异常: {}", ds.getCode(), e.getMessage());
        }

        String oldStatus = ds.getStatus();
        int failures = ds.getConsecutiveFailures() == null ? 0 : ds.getConsecutiveFailures();
        Integer originalInterval = ds.getSyncIntervalHours();

        if (healthy) {
            ds.setConsecutiveFailures(0);
            ds.setStatus("healthy");
        } else {
            failures++;
            ds.setConsecutiveFailures(failures);
            int threshold = config.getHealth().getFailureThreshold();
            if (failures >= threshold) {
                if (!"error".equals(oldStatus)) {
                    log.warn("[健康检查] 数据源进入 error 状态: code={}, 连续失败 {} 次", ds.getCode(), failures);
                    // 自动降频: 抬高同步间隔
                    Integer degraded = config.getHealth().getDegradedIntervalHours();
                    if (degraded != null && degraded > 0 && originalInterval != null && originalInterval < degraded) {
                        ds.setSyncIntervalHours(degraded);
                    }
                }
                ds.setStatus("error");
            } else {
                ds.setStatus("warning");
            }
        }
        ds.setLastHealthCheckAt(LocalDateTime.now());
        dataSourceMapper.updateById(ds);
        registry.updateCache(ds);

        if (!Objects.equals(oldStatus, ds.getStatus())) {
            log.info("[健康检查] 状态变化: code={}, {} -> {}", ds.getCode(), oldStatus, ds.getStatus());
        }
        return healthy;
    }
}
