package com.marketai.backend.ai.datasource.impl;

import org.springframework.stereotype.Component;

/**
 * G2 评测连接器 — Phase 1 Mock
 * TODO: 接入 G2 Data API (https://data.g2.com), 需企业账号 + api_key
 * 指标语义: review_count (该关键词相关产品的累计评论数)
 */
@Component
public class G2Connector extends AbstractMockConnector {
    @Override public String getSourceName() { return "g2"; }
    @Override public String getDisplayName() { return "G2 评测"; }
    @Override public String getCategory() { return "review"; }
    @Override public double getDefaultConfidence() { return 0.8; }
    @Override protected String metricType() { return "review_count"; }
    @Override protected double baseValue() { return 100; }
    @Override protected double amplitudeRatio() { return 0.2; }
}
