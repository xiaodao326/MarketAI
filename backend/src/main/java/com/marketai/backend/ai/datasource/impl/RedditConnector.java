package com.marketai.backend.ai.datasource.impl;

import org.springframework.stereotype.Component;

/**
 * Reddit 连接器 — Phase 1 Mock
 * TODO: 接入 Reddit API (OAuth2 + client_secret)
 */
@Component
public class RedditConnector extends AbstractMockConnector {
    @Override public String getSourceName() { return "reddit"; }
    @Override public String getDisplayName() { return "Reddit"; }
    @Override public String getCategory() { return "social"; }
    @Override public double getDefaultConfidence() { return 0.5; }
    @Override protected String metricType() { return "social_mentions"; }
    @Override protected double baseValue() { return 2000; }
    @Override protected double amplitudeRatio() { return 0.5; }
}
