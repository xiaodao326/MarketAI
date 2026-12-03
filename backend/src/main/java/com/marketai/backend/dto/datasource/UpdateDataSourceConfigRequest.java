package com.marketai.backend.dto.datasource;

import lombok.Data;

import java.util.Map;

/**
 * 更新数据源全局配置请求。
 */
@Data
public class UpdateDataSourceConfigRequest {

    /** 全局配置（明文提交，敏感字段由服务加密存储）。 */
    private Map<String, Object> config;

    /** 基础同步间隔（小时），可选，合法范围 0–168；0 表示仅手动同步。 */
    private Integer syncIntervalHours;
}
