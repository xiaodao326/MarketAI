package com.marketai.backend.ai.datasource.impl;

import org.springframework.stereotype.Component;

/**
 * Google Trends 连接器 — Phase 1 Mock
 * TODO: 接入 pytrends-style 非官方 API 或 SerpAPI
 */
@Component
public class GoogleTrendsConnector extends AbstractMockConnector {
    @Override public String getSourceName() { return "google_trends"; }
    @Override public String getDisplayName() { return "Google 趋势"; }
    @Override public String getCategory() { return "search"; }
    @Override public double getDefaultConfidence() { return 0.7; }
    @Override protected String metricType() { return "search_volume"; }
    @Override protected double baseValue() { return 50; }       // GT 指数 0-100
    @Override protected double amplitudeRatio() { return 0.4; }
}
