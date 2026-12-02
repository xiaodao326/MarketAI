package com.marketai.backend.ai.datasource;

import com.marketai.backend.ai.datasource.dto.ProjectFetchResult;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.entity.Project;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 数据源连接器接口
 * 每个数据源独立实现此接口, 通过 Spring 自动注入到 CollectorService
 */
public interface DataSourceConnector {

    /** 数据源唯一标识, 对应 trend_data.source 字段 */
    String getSourceName();

    /**
     * 采集指定关键词在时间范围内的趋势数据
     * @param keyword   监控关键词
     * @param startDate 起始日期 (含)
     * @param endDate   结束日期 (含)
     * @return 按日粒度的趋势数据点列表, projectId 由调用方填充
     */
    List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate);

    /**
     * 带有效配置的采集入口。连接器保持无状态单例, 配置每次调用传入, 避免并发串配置。
     * 默认忽略配置, 由需要读取配置的连接器覆盖。
     */
    default List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate,
                                       Map<String, Object> config) {
        return fetch(keyword, startDate, endDate);
    }

    /** 健康检查: 验证数据源是否可正常访问 */
    boolean healthCheck();

    /**
     * 带有效配置的健康检查。默认忽略配置, 由需要读取配置的连接器覆盖。
     */
    default boolean healthCheck(Map<String, Object> config) {
        return healthCheck();
    }

    /**
     * 项目级采集入口。默认按项目关键词逐个调用 {@link #fetch(String, LocalDate, LocalDate, Map)}，
     * 并跳过 null/空白关键词，避免连接器对无效关键词报错或写入脏数据。
     *
     * <p>需要一次性读取项目级数据（如竞品 app 列表）的连接器覆盖此方法，避免重复请求。</p>
     */
    default List<TrendDataPoint> fetchForProject(Project project, LocalDate startDate, LocalDate endDate,
                                                 Map<String, Object> config) {
        List<TrendDataPoint> all = new ArrayList<>();
        if (project.getKeywords() == null) {
            return all;
        }
        for (String keyword : project.getKeywords()) {
            if (keyword == null || keyword.isBlank()) {
                continue;
            }
            all.addAll(fetch(keyword, startDate, endDate, config));
        }
        return all;
    }

    /**
     * 带降级信息的项目级采集入口，采集器使用此方法判断 success / partial / failed。
     *
     * <p>默认把 {@link #fetchForProject} 的结果视为全部成功；需要表达 robots/403 或
     * 单个单元失败的连接器覆盖此方法。返回 {@code degradedUnits > 0} 不会被采集器重试，
     * 只有抛异常才会重试。</p>
     */
    default ProjectFetchResult fetchForProjectResult(Project project, LocalDate startDate, LocalDate endDate,
                                                     Map<String, Object> config) {
        return new ProjectFetchResult(fetchForProject(project, startDate, endDate, config), 0, null);
    }
}
