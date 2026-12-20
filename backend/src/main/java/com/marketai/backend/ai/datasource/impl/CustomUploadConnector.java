package com.marketai.backend.ai.datasource.impl;

import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Collections;
import java.util.List;

/**
 * 用户自定义上传连接器
 * 不参与定时采集 (sync_interval_hours=0), 由 POST /api/v2/datasources/custom_upload/import 上传 CSV 触发入库
 */
@Component
public class CustomUploadConnector implements DataSourceConnector {

    @Override public String getSourceName() { return "custom_upload"; }
    @Override public String getDisplayName() { return "自定义上传"; }
    @Override public String getCategory() { return "custom"; }
    @Override public String getMetricType() { return "custom"; }
    @Override public String getCrawlMode() { return "upload"; }
    @Override public double getDefaultConfidence() { return 1.0; }

    @Override
    public String getDescription() {
        return "上传自定义 CSV 市场数据（支持搜索热度、社媒讨论、评论数、情感分等指标），即时入库并驱动图表分析";
    }

    @Override
    public List<String> getConfigFields() {
        return List.of("max_file_size_mb");
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate) {
        return Collections.emptyList();
    }

    @Override
    public boolean healthCheck() {
        return true;
    }
}
