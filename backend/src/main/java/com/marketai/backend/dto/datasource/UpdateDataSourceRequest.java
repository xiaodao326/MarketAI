package com.marketai.backend.dto.datasource;

import lombok.Data;

import java.util.Map;

/**
 * 更新单个数据源配置请求
 * - 字段全部 nullable: 仅修改非空字段
 * - config 中传入的敏感字段为明文, 服务端 AES 加密落盘
 * - scope=user 时仅修改当前用户的覆盖配置; scope=platform 时修改平台默认 (需管理员)
 */
@Data
public class UpdateDataSourceRequest {
    private Boolean enabled;
    private Integer syncIntervalHours;
    private Map<String, Object> config;
    /** 作用域: user (默认) / platform */
    private String scope = "user";
}
