package com.marketai.backend.ai.datasource.impl;

import org.springframework.stereotype.Component;

/**
 * 知乎热榜连接器 — Phase 1 Mock
 * TODO: 接入知乎热榜 API (无官方公开接口, 需爬虫)
 */
@Component
public class ZhihuConnector extends AbstractMockConnector {
    @Override public String getSourceName() { return "zhihu"; }
    @Override public String getDisplayName() { return "知乎热榜"; }
    @Override public String getCategory() { return "social"; }
    @Override public double getDefaultConfidence() { return 0.6; }
    @Override protected String metricType() { return "social_mentions"; }
    @Override protected double baseValue() { return 1500; }
    @Override protected double amplitudeRatio() { return 0.4; }
}
