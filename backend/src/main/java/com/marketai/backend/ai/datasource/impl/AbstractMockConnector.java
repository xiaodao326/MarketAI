package com.marketai.backend.ai.datasource.impl;

import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Mock Connector 基类
 * 根据关键词哈希生成稳定可重现的时序数据, Phase 1 用于演示
 * 接入真实 API 时直接 extends 替换 fetch() 即可
 */
public abstract class AbstractMockConnector implements DataSourceConnector {

    protected abstract String metricType();
    protected abstract double baseValue();
    protected abstract double amplitudeRatio();

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate) {
        long seed = (long) keyword.hashCode() * 31L + getSourceName().hashCode();
        Random rng = new Random(seed);
        double base = baseValue() + (Math.abs(seed) % (long) baseValue());
        double amp = base * amplitudeRatio();

        List<TrendDataPoint> out = new ArrayList<>();
        LocalDate cur = startDate;
        int idx = 0;
        while (!cur.isAfter(endDate)) {
            double sine = Math.sin(2 * Math.PI * idx / 30.0);
            double noise = (rng.nextDouble() - 0.5) * 0.2 * base;
            double v = Math.max(0, base + amp * sine + noise);
            out.add(TrendDataPoint.builder()
                    .keyword(keyword)
                    .source(getSourceName())
                    .metricType(metricType())
                    .value(BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP))
                    .confidence(BigDecimal.valueOf(getDefaultConfidence()))
                    .dataDate(cur)
                    .build());
            cur = cur.plusDays(1);
            idx++;
        }
        return out;
    }

    @Override
    public boolean healthCheck() {
        return true;
    }
}
