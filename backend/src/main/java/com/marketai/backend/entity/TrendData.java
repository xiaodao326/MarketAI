package com.marketai.backend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.marketai.backend.handler.JsonMapTypeHandler;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "trend_data", autoResultMap = true)
public class TrendData {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long projectId;

    private String keyword;

    /** 数据源 code: baidu_index / weibo / google_trends ... (保留兼容旧逻辑) */
    private String source;

    /** 数据源 ID, 外键到 data_sources, 用于按源聚合 */
    private Long sourceId;

    /** 指标类型: search_volume / social_mentions / sentiment_score */
    private String metricType;

    private BigDecimal value;

    /** 原始数据备份, 排查数据质量 */
    @TableField(typeHandler = JsonMapTypeHandler.class)
    private Map<String, Object> rawData;

    /** 数据可信度 0-1 */
    private BigDecimal confidence;

    private LocalDate dataDate;

    private LocalDateTime createdAt;
}
