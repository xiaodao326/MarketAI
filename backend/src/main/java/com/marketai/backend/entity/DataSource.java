package com.marketai.backend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.marketai.backend.handler.JsonMapTypeHandler;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 数据源平台级配置
 * config 字段中以 _key/_token/_secret 结尾的值会被 AES 加密落盘
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
// autoResultMap 必须开启, 否则 SELECT 时 typeHandler 不生效, JSON 列返回 null
@TableName(value = "data_sources", autoResultMap = true)
public class DataSource {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String code;
    private String name;
    private String category;
    private Boolean enabled;
    private Integer syncIntervalHours;

    @TableField(typeHandler = JsonMapTypeHandler.class)
    private Map<String, Object> config;

    private String status;
    private Integer consecutiveFailures;
    private LocalDateTime lastHealthCheckAt;
    private LocalDateTime lastSyncAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
