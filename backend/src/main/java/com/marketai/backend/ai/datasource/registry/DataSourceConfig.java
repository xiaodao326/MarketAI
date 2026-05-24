package com.marketai.backend.ai.datasource.registry;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 数据源默认配置, 绑定 application.yml 中 marketai.datasource.*
 *
 *  marketai:
 *    datasource:
 *      collect:
 *        max-concurrent-sources: 5
 *        retry-times: 2
 *      health:
 *        enabled: true
 *        interval-ms: 300000
 *        failure-threshold: 3
 *        degraded-interval-hours: 24
 *      sources:
 *        baidu_index:
 *          base-url: https://index.baidu.com/api
 *          bduss_token: xxx
 *
 * 字段说明:
 *   - sources: code -> 默认 Map<String,Object>, 由 Registry 启动时合并到 data_sources.config
 *   - 敏感字段 (以 _key/_token/_secret 结尾) 写入 DB 前 AES 加密
 */
@Data
@Component
@ConfigurationProperties(prefix = "marketai.datasource")
public class DataSourceConfig {

    private Integer collectIntervalHours = 6;

    private Collect collect = new Collect();
    private Health health = new Health();
    private Map<String, Map<String, Object>> sources = new HashMap<>();

    @Data
    public static class Collect {
        private Integer maxConcurrentSources = 5;
        private Integer retryTimes = 2;
    }

    @Data
    public static class Health {
        private Boolean enabled = true;
        private Long intervalMs = 300_000L;
        private Integer failureThreshold = 3;
        private Integer degradedIntervalHours = 24;
    }

    public Map<String, Object> defaultsFor(String code) {
        return sources.getOrDefault(code, new HashMap<>());
    }
}
