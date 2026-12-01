package com.marketai.backend.vo.datasource;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 数据源全局配置响应，config 已脱敏。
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
    private String status;
    private LocalDateTime lastHealthCheckAt;
    private LocalDateTime lastSyncAt;
    private Map<String, Object> config;
    /** 是否存在对应连接器实现。 */
    private boolean connectorAvailable;
}
