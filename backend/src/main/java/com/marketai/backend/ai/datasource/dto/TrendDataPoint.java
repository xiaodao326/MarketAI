package com.marketai.backend.ai.datasource.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 采集到的趋势数据点, 由连接器填充后放入 Redis 队列
 * projectId 由 CollectorService 在入队前设置
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TrendDataPoint {
    private Long projectId;
    private String keyword;
    /** 数据源: baidu_index / weibo */
    private String source;
    /** 数据源 ID, 关联 data_sources.id */
    private Long sourceId;
    /** 指标类型: search_volume / social_mentions */
    private String metricType;
    private BigDecimal value;
    private LocalDate dataDate;
    /** 原始数据备份, 必须为合法 JSON 字符串或 null */
    private String rawData;
    /** 数据可信度 0-1, 为空时由采集流程补默认值 */
    private BigDecimal confidence;
}
