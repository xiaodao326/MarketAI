package com.marketai.backend.dto.datasource;

import lombok.Data;

/**
 * 启用 / 禁用数据源请求。
 */
@Data
public class ToggleDataSourceRequest {

    /** 是否启用。 */
    private Boolean enabled;
}
