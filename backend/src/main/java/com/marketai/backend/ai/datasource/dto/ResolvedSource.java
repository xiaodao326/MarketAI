package com.marketai.backend.ai.datasource.dto;

import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.entity.DataSourceInfo;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * 解析后的数据源：全局配置与用户配置合并后的连接器、配置与启用状态。
 * 调用方自行决定「禁用 / 无连接器」时跳过还是报错。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ResolvedSource {

    /** 数据库中的数据源定义。 */
    private DataSourceInfo source;

    /** 对应连接器，可能为空（该数据源尚未实现）。 */
    private DataSourceConnector connector;

    /** 全局配置解密后叠加用户配置的有效配置。 */
    private Map<String, Object> config;

    /** 全局与用户开关合并后的有效启用状态。 */
    private boolean enabled;
}
