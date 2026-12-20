package com.marketai.backend.dto.datasource;

import lombok.Data;

/** 实时爬虫试抓预览请求 */
@Data
public class CrawlPreviewRequest {
    /** 试抓关键词 (必填) */
    private String keyword;
    /** 采集天数 (默认 7, 范围 1-30) */
    private Integer days = 7;
}
