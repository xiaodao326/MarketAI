package com.marketai.backend.dto.datasource;

import lombok.Data;

import java.util.Map;

/**
 * 更新用户级数据源配置请求。
 */
@Data
public class UpdateUserDataSourceRequest {

    /** 用户是否启用该数据源，为空时默认启用。 */
    private Boolean enabled;

    /** 用户自定义配置（明文提交，敏感字段由服务加密存储）。 */
    private Map<String, Object> customConfig;
}
