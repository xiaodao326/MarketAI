package com.marketai.backend.ai.datasource.impl;

import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.entity.Project;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 自定义上传数据源连接器（占位）。
 * <p>
 * 仅用于让 {@code DataSourceRegistry} 感知 {@code custom_upload} 已有连接器，
 * 便于启用/禁用校验。实际导入由上传服务完成，因此不参与定时采集，
 * 也不返回任何数据点。
 */
@Component
public class CustomUploadConnector implements DataSourceConnector {

    @Override
    public String getSourceName() {
        return "custom_upload";
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate) {
        return List.of();
    }

    /** 自定义上传不参与定时采集，项目级调用返回空 */
    @Override
    public List<TrendDataPoint> fetchForProject(Project project, LocalDate startDate, LocalDate endDate,
                                                Map<String, Object> config) {
        return List.of();
    }

    @Override
    public boolean healthCheck() {
        return true;
    }
}
