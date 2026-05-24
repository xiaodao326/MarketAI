package com.marketai.backend.ai.datasource.impl;

import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Collections;
import java.util.List;

/**
 * 用户自定义上传连接器
 * 不参与定时采集 (sync_interval_hours=0), 由 /api/v2/datasources/custom_upload/sync 上传 CSV/Excel 触发入库
 * fetch() 始终返回空, 健康检查恒为 true
 */
@Component
public class CustomUploadConnector implements DataSourceConnector {

    @Override public String getSourceName() { return "custom_upload"; }
    @Override public String getDisplayName() { return "自定义上传"; }
    @Override public String getCategory() { return "custom"; }
    @Override public double getDefaultConfidence() { return 1.0; }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate) {
        return Collections.emptyList();
    }

    @Override
    public boolean healthCheck() {
        return true;
    }
}
