package com.marketai.backend.ai.datasource.impl;

import org.springframework.stereotype.Component;

/**
 * Twitter/X 连接器 — Phase 1 Mock
 * TODO: 接入 Twitter API v2 (需 Bearer Token)
 */
@Component
public class TwitterConnector extends AbstractMockConnector {
    @Override public String getSourceName() { return "twitter"; }
    @Override public String getDisplayName() { return "Twitter/X"; }
    @Override public String getCategory() { return "social"; }
    @Override public double getDefaultConfidence() { return 0.5; }
    @Override protected String metricType() { return "social_mentions"; }
    @Override protected double baseValue() { return 5000; }
    @Override protected double amplitudeRatio() { return 0.5; }
}
