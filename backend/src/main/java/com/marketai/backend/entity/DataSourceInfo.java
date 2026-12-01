package com.marketai.backend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 数据源全局配置实体 (data_sources)
 * config 为 JSON 列, 以原始字符串存储, 由 Service 层使用 ObjectMapper 解析。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("data_sources")
public class DataSourceInfo {

    /** 健康 */
    public static final String STATUS_HEALTHY = "healthy";
    /** 告警 (连续失败 1-2 次) */
    public static final String STATUS_WARNING = "warning";
    /** 异常 (连续失败 3 次及以上) */
    public static final String STATUS_ERROR = "error";
    /** 已禁用 */
    public static final String STATUS_DISABLED = "disabled";

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 唯一编码, 与连接器 getSourceName() 对应 */
    private String code;

    /** 显示名称 */
    private String name;

    /** 分类: search/social/review/custom */
    private String category;

    /** 是否启用 */
    private Boolean enabled;

    /** 基础同步间隔(小时) */
    private Integer syncIntervalHours;

    /** 数据源配置 JSON 字符串, 敏感值加密存储 */
    private String config;

    /** 状态: healthy/warning/error/disabled */
    private String status;

    private LocalDateTime lastHealthCheckAt;
    private LocalDateTime lastSyncAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
