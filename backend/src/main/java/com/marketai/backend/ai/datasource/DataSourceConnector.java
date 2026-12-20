package com.marketai.backend.ai.datasource;

import com.marketai.backend.ai.datasource.dto.TrendDataPoint;

import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 数据源连接器接口
 * 每个数据源独立实现, Spring 自动收集后由 DataSourceRegistry 注册
 */
public interface DataSourceConnector {

    /** 数据源唯一标识 code, 对应 data_sources.code */
    String getSourceName();

    /** 展示名称 (默认 = code, 子类可覆盖) */
    default String getDisplayName() {
        return getSourceName();
    }

    /** 类别: search / social / review / custom */
    default String getCategory() {
        return "search";
    }

    /** 数据源能力描述, 供前端数据源中心展示 */
    default String getDescription() {
        return "";
    }

    /** 该数据源产出的主要指标类型: search_volume / social_mentions / review_count / custom */
    default String getMetricType() {
        return "search_volume";
    }

    /** 采集模式: live (公开抓取) / hybrid (公开+凭证增强) / api_key (需凭证) / upload (手动导入) */
    default String getCrawlMode() {
        return "live";
    }

    /** 推荐或必需的配置键列表 (供前端配置表单动态渲染) */
    default List<String> getConfigFields() {
        return Collections.emptyList();
    }

    /** 默认数据可信度 0-1, 子类可覆盖 (Mock 数据通常调低) */
    default double getDefaultConfidence() {
        return 1.0;
    }

    /**
     * 采集指定关键词在时间范围内的趋势数据 (无外部配置版本)
     * @return 按日粒度的趋势数据点列表; projectId / sourceId 由调用方填充
     */
    List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate);

    /**
     * 带运行时配置(已解密平台默认 + 用户覆盖)的采集方法
     * 为什么保留 default 委托: 兼容已有测试与无需配置的简单 Connector
     */
    default List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate, Map<String, Object> config) {
        return fetch(keyword, startDate, endDate);
    }

    /** 健康检查: 验证数据源是否可正常访问 */
    boolean healthCheck();

    /** 带运行时配置的健康检查 */
    default boolean healthCheck(Map<String, Object> config) {
        return healthCheck();
    }
}
