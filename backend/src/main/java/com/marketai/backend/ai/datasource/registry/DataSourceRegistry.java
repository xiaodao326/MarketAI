package com.marketai.backend.ai.datasource.registry;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.crypto.ConfigSecurityHelper;
import com.marketai.backend.entity.DataSource;
import com.marketai.backend.mapper.DataSourceMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 数据源注册中心
 *
 * 启动流程:
 *   1. Spring 注入所有 DataSourceConnector Bean (按 getSourceName / code 索引)
 *   2. 加载 data_sources 表所有记录
 *   3. 对每个 Connector:
 *      - DB 中已存在 -> 使用 DB 配置
 *      - DB 中不存在 -> 用 DataSourceConfig 默认值 + Connector 元数据 (name/category) 初始化插入
 *   4. 缓存到 connectorMap & metaMap, 提供 getConnector(code) / getAllConnectors()
 *
 * 运行时配置变更后需调用 refresh() 重新加载 (在更新接口里触发)
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DataSourceRegistry {

    private final List<DataSourceConnector> connectorBeans;
    private final DataSourceMapper dataSourceMapper;
    private final DataSourceConfig defaultsConfig;
    private final ConfigSecurityHelper security;

    private final Map<String, DataSourceConnector> connectorMap = new ConcurrentHashMap<>();
    private final Map<String, DataSource> metaMap = new ConcurrentHashMap<>();

    @PostConstruct
    public void init() {
        for (DataSourceConnector c : connectorBeans) {
            connectorMap.put(c.getSourceName(), c);
        }
        log.info("[Registry] 发现 {} 个 Connector Bean: {}", connectorMap.size(), connectorMap.keySet());

        // DB 已存在的记录
        List<DataSource> existing = dataSourceMapper.selectList(null);
        Map<String, DataSource> byCode = new HashMap<>();
        for (DataSource ds : existing) byCode.put(ds.getCode(), ds);

        // 对每个 Connector 确保 DB 中有一条对应记录
        for (DataSourceConnector c : connectorBeans) {
            String code = c.getSourceName();
            DataSource ds = byCode.get(code);
            if (ds == null) {
                ds = createDefaultRecord(c);
                dataSourceMapper.insert(ds);
                log.info("[Registry] 初始化新数据源: code={}", code);
            } else {
                // 合并默认配置: DB 中缺失的字段补齐, 已有字段不覆盖
                ds = mergeDefaults(ds, c);
            }
            metaMap.put(code, ds);
        }
    }

    public Optional<DataSourceConnector> getConnector(String code) {
        return Optional.ofNullable(connectorMap.get(code));
    }

    public List<DataSourceConnector> getAllConnectors() {
        return List.copyOf(connectorMap.values());
    }

    public Optional<DataSource> getMeta(String code) {
        return Optional.ofNullable(metaMap.get(code));
    }

    public List<DataSource> getAllMeta() {
        return List.copyOf(metaMap.values());
    }

    /** 重新从 DB 加载元数据缓存 (配置变更后调用) */
    public void refresh() {
        List<DataSource> all = dataSourceMapper.selectList(null);
        metaMap.clear();
        for (DataSource ds : all) metaMap.put(ds.getCode(), ds);
        log.info("[Registry] 元数据已刷新: {} 条", all.size());
    }

    /** Connector 提供的元数据 (优先于 yml) — 子类可重写 getDisplayName / getCategory */
    private DataSource createDefaultRecord(DataSourceConnector c) {
        String code = c.getSourceName();
        Map<String, Object> defaults = defaultsConfig.defaultsFor(code);
        return DataSource.builder()
                .code(code)
                .name(c.getDisplayName())
                .category(c.getCategory())
                .enabled(true)
                .syncIntervalHours(defaultsConfig.getCollectIntervalHours())
                .config(security.encryptSensitive(defaults))
                .status("healthy")
                .consecutiveFailures(0)
                .build();
    }

    private DataSource mergeDefaults(DataSource ds, DataSourceConnector c) {
        Map<String, Object> defaults = defaultsConfig.defaultsFor(c.getSourceName());
        if (defaults.isEmpty()) return ds;
        Map<String, Object> current = ds.getConfig() != null ? ds.getConfig() : new HashMap<>();
        boolean changed = false;
        for (Map.Entry<String, Object> e : defaults.entrySet()) {
            if (!current.containsKey(e.getKey()) || current.get(e.getKey()) == null) {
                Object v = e.getValue();
                if (security.isSensitive(e.getKey()) && v instanceof String s && !s.isEmpty()) {
                    v = security.encryptSensitive(Map.of(e.getKey(), s)).get(e.getKey());
                }
                current.put(e.getKey(), v);
                changed = true;
            }
        }
        if (changed) {
            ds.setConfig(current);
            dataSourceMapper.updateById(ds);
        }
        return ds;
    }

    /** 仅供 Service / HealthChecker 写回 DB 后同步缓存 */
    public void updateCache(DataSource ds) {
        metaMap.put(ds.getCode(), ds);
    }
}
