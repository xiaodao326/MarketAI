package com.marketai.backend.ai.datasource;

import com.marketai.backend.ai.datasource.dto.TrendDataPoint;

import java.time.LocalDate;
import java.util.List;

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

    /** 默认数据可信度 0-1, 子类可覆盖 (Mock 数据通常调低) */
    default double getDefaultConfidence() {
        return 1.0;
    }

    /**
     * 采集指定关键词在时间范围内的趋势数据
     * @return 按日粒度的趋势数据点列表; projectId / sourceId 由调用方填充
     */
    List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate);

    /** 健康检查: 验证数据源是否可正常访问 */
    boolean healthCheck();
}
