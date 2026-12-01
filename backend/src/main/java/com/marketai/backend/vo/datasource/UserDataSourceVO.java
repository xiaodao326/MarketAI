package com.marketai.backend.vo.datasource;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * 当前用户视角的数据源配置响应，customConfig 已脱敏。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserDataSourceVO {

    private String code;
    private String name;
    private String category;
    /** 全局是否启用。 */
    private Boolean enabled;
    /** 用户是否启用（无用户配置行时视为启用）。 */
    private boolean userEnabled;
    /** 用户是否配置了自定义配置。 */
    private boolean hasCustomConfig;
    private Map<String, Object> customConfig;
    /** 全局开关与用户开关的合并结果。 */
    private boolean effectiveEnabled;
}
