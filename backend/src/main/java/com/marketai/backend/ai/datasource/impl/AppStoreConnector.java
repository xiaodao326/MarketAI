package com.marketai.backend.ai.datasource.impl;

import org.springframework.stereotype.Component;

/**
 * App Store 评论连接器 — Phase 1 Mock
 * TODO: 接入 iTunes Search API + RSS feed, 抓取关键词相关 App 的评论数
 */
@Component
public class AppStoreConnector extends AbstractMockConnector {
    @Override public String getSourceName() { return "app_store"; }
    @Override public String getDisplayName() { return "App Store"; }
    @Override public String getCategory() { return "review"; }
    @Override public double getDefaultConfidence() { return 0.7; }
    @Override protected String metricType() { return "review_count"; }
    @Override protected double baseValue() { return 300; }
    @Override protected double amplitudeRatio() { return 0.3; }
}
