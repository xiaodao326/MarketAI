package com.marketai.backend.vo.datasource;

import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 单源实时爬虫试抓响应（不写库，供管理端调试与原始证据预览）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CrawlPreviewVO {

    private String sourceCode;
    private String sourceName;
    private String keyword;
    private boolean success;
    private long durationMs;
    private int count;
    private List<TrendDataPoint> points;
    private String errorMessage;
}
