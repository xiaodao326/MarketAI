package com.marketai.backend.dto.datasource;

import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** 实时爬虫试抓预览响应 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CrawlPreviewVO {
    private String sourceCode;
    private String sourceName;
    private String keyword;
    private String crawlMode;
    private boolean success;
    private long durationMs;
    private int count;
    private List<TrendDataPoint> points;
    private String errorMessage;
}
