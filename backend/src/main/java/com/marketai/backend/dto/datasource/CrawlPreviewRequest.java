package com.marketai.backend.dto.datasource;

import lombok.Data;

/**
 * 实时爬虫试抓请求体（不写入数据库）。
 */
@Data
public class CrawlPreviewRequest {

    /** 试抓关键词 */
    private String keyword;

    /** 抓取天数窗口（1-30，默认 7） */
    private Integer days = 7;
}
