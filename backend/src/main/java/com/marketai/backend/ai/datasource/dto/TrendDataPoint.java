package com.marketai.backend.ai.datasource.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/**
 * 采集到的趋势数据点, 由连接器填充后放入 Redis 队列
 * projectId / sourceId 由 CollectorService 在入队前设置
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TrendDataPoint {
    private Long projectId;
    private Long sourceId;
    private String keyword;
    /** 数据源 code (baidu_index / weibo / google_trends ...) */
    private String source;
    /** 指标类型: search_volume / social_mentions / sentiment_score */
    private String metricType;
    private BigDecimal value;
    private LocalDate dataDate;
    /** 原始数据 (可选) */
    private Map<String, Object> rawData;
    /** 数据可信度 0-1 (默认 1.00) */
    private BigDecimal confidence;
}
