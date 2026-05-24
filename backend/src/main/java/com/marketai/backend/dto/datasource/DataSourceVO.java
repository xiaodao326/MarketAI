package com.marketai.backend.dto.datasource;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 数据源对外视图; config 字段已脱敏 (敏感字段只显示前 4 位 + ****)
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DataSourceVO {
    private Long id;
    private String code;
    private String name;
    private String category;
    private Boolean enabled;
    private Integer syncIntervalHours;
    private Map<String, Object> config;
    private String status;
    private Integer consecutiveFailures;
    private LocalDateTime lastHealthCheckAt;
    private LocalDateTime lastSyncAt;
    /** 用户级配置: 是否覆盖了平台默认 */
    private Boolean userOverride;
}
