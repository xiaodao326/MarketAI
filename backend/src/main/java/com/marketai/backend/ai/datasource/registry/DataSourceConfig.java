package com.marketai.backend.ai.datasource.registry;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 多数据源全局配置 — 绑定 application.yml 中的 marketai.datasource 节点。
 *
 * <p>同时标注 {@code @Component}，以便直接注入到注册中心、采集服务等组件中。</p>
 */
@Component
@ConfigurationProperties(prefix = "marketai.datasource")
public class DataSourceConfig {

    /** 数据源健康检查间隔（毫秒），默认 5 分钟。 */
    private int healthCheckIntervalMs = 300_000;

    /** 单个数据源同步时的并发信号量许可数。 */
    private int syncSemaphorePermits = 5;

    /** 敏感配置项加密密钥（Base64 编码的 32 字节 AES-256 密钥），为空时使用开发密钥或生产环境启动失败。 */
    private String encryptionKey = "";

    /** 内置数据源默认定义列表。 */
    private List<SourceDefault> sources = new ArrayList<>();

    public int getHealthCheckIntervalMs() {
        return healthCheckIntervalMs;
    }

    public void setHealthCheckIntervalMs(int healthCheckIntervalMs) {
        this.healthCheckIntervalMs = healthCheckIntervalMs;
    }

    public int getSyncSemaphorePermits() {
        return syncSemaphorePermits;
    }

    public void setSyncSemaphorePermits(int syncSemaphorePermits) {
        this.syncSemaphorePermits = syncSemaphorePermits;
    }

    public String getEncryptionKey() {
        return encryptionKey;
    }

    public void setEncryptionKey(String encryptionKey) {
        this.encryptionKey = encryptionKey;
    }

    public List<SourceDefault> getSources() {
        return sources;
    }

    public void setSources(List<SourceDefault> sources) {
        this.sources = sources;
    }

    /**
     * 单个内置数据源的默认配置。
     */
    public static class SourceDefault {

        /** 数据源唯一编码，例如 baidu_index。 */
        private String code;

        /** 数据源展示名称。 */
        private String name;

        /** 数据源分类，例如 search / social / review。 */
        private String category;

        /** 是否默认启用。 */
        private boolean enabled;

        /** 同步间隔（小时），默认 6 小时。 */
        private int syncIntervalHours = 6;

        /** 数据源初始化配置，包含认证信息等。 */
        private Map<String, Object> config = new LinkedHashMap<>();

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getCategory() {
            return category;
        }

        public void setCategory(String category) {
            this.category = category;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getSyncIntervalHours() {
            return syncIntervalHours;
        }

        public void setSyncIntervalHours(int syncIntervalHours) {
            this.syncIntervalHours = syncIntervalHours;
        }

        public Map<String, Object> getConfig() {
            return config;
        }

        public void setConfig(Map<String, Object> config) {
            this.config = config;
        }
    }
}
