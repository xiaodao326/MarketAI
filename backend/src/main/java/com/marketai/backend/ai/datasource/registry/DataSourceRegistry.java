package com.marketai.backend.ai.datasource.registry;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.crypto.ConfigCryptoService;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.mapper.DataSourceMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 数据源连接器注册中心。
 *
 * <p>启动时收集所有 {@link DataSourceConnector} Bean，按 {@code getSourceName()} 建立编码索引；
 * 同时以 {@link DataSourceConfig#getSources()} 为准，把数据库中缺失的数据源默认记录补齐，
 * 已存在的记录不做覆盖。</p>
 */
@Slf4j
@Component
public class DataSourceRegistry implements ApplicationRunner {

    /** 连接器编码 → 连接器实例。 */
    private final Map<String, DataSourceConnector> connectors;

    private final DataSourceMapper dataSourceMapper;
    private final DataSourceConfig dataSourceConfig;
    private final ObjectMapper objectMapper;
    private final ConfigCryptoService crypto;

    public DataSourceRegistry(List<DataSourceConnector> connectors,
                              DataSourceMapper dataSourceMapper,
                              DataSourceConfig dataSourceConfig,
                              ObjectMapper objectMapper,
                              ConfigCryptoService crypto) {
        this.connectors = Collections.unmodifiableMap(connectors.stream()
                .collect(Collectors.toMap(
                        DataSourceConnector::getSourceName,
                        Function.identity(),
                        (first, second) -> {
                            log.warn("数据源连接器编码重复：{}，保留第一个实现 {}，忽略 {}",
                                    first.getSourceName(),
                                    first.getClass().getName(),
                                    second.getClass().getName());
                            return first;
                        },
                        LinkedHashMap::new)));
        this.dataSourceMapper = dataSourceMapper;
        this.dataSourceConfig = dataSourceConfig;
        this.objectMapper = objectMapper;
        this.crypto = crypto;
    }

    /**
     * 按编码获取连接器。
     */
    public Optional<DataSourceConnector> getConnector(String code) {
        return Optional.ofNullable(connectors.get(code));
    }

    /**
     * 获取全部连接器（编码 → 实例），只读视图。
     */
    public Map<String, DataSourceConnector> getAllConnectors() {
        return connectors;
    }

    /**
     * 判断指定编码是否存在连接器。
     */
    public boolean hasConnector(String code) {
        return connectors.containsKey(code);
    }

    /**
     * 启动时补齐 data_sources 中缺失的默认数据源记录。
     *
     * <p>数据库异常只记录日志，不阻止应用启动；已存在的编码不会被覆盖。</p>
     */
    @Override
    public void run(ApplicationArguments args) {
        try {
            List<DataSourceInfo> existing = dataSourceMapper.selectList(null);
            Set<String> existingCodes = existing == null ? Set.of() : existing.stream()
                    .map(DataSourceInfo::getCode)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());

            for (DataSourceConfig.SourceDefault sourceDefault : dataSourceConfig.getSources()) {
                String code = sourceDefault.getCode();
                if (code == null || existingCodes.contains(code)) {
                    continue;
                }
                try {
                    dataSourceMapper.insert(buildDefaultRow(sourceDefault));
                    log.info("已初始化数据源默认记录：{}", code);
                } catch (Exception e) {
                    // 单条失败不能中断其余缺失记录的补齐
                    log.error("初始化数据源默认记录失败：{}", code, e);
                }
            }
        } catch (Exception e) {
            log.error("初始化数据源默认记录失败，跳过本次补齐", e);
        }
    }

    /**
     * 根据默认配置构造 data_sources 行；时间戳留空以使用数据库默认值。
     *
     * <p>默认配置中的敏感字段在入库前加密；没有连接器的源即使默认启用也只落库为
     * disabled，避免 60 秒调度反复触发永远失败的源。</p>
     */
    private DataSourceInfo buildDefaultRow(DataSourceConfig.SourceDefault sourceDefault) {
        Map<String, Object> config = sourceDefault.getConfig() == null
                ? Map.of()
                : sourceDefault.getConfig();
        String configJson;
        try {
            configJson = objectMapper.writeValueAsString(crypto.encryptSensitive(config));
        } catch (JsonProcessingException e) {
            log.warn("数据源 {} 默认配置序列化失败，使用空配置", sourceDefault.getCode(), e);
            configJson = "{}";
        }

        boolean supported = hasConnector(sourceDefault.getCode());
        if (sourceDefault.isEnabled() && !supported) {
            log.warn("数据源 {} 默认启用但缺少连接器，按禁用初始化", sourceDefault.getCode());
        }
        boolean enabled = sourceDefault.isEnabled() && supported;

        return DataSourceInfo.builder()
                .code(sourceDefault.getCode())
                .name(sourceDefault.getName())
                .category(sourceDefault.getCategory())
                .enabled(enabled)
                .syncIntervalHours(sourceDefault.getSyncIntervalHours())
                .config(configJson)
                .status(enabled ? DataSourceInfo.STATUS_HEALTHY : DataSourceInfo.STATUS_DISABLED)
                .build();
    }
}
