package com.marketai.backend.service;

import com.marketai.backend.dto.datasource.DataSourceVO;
import com.marketai.backend.dto.datasource.SourceStatsVO;
import com.marketai.backend.dto.datasource.UpdateDataSourceRequest;
import com.marketai.backend.entity.DataSyncLog;

import java.util.List;

public interface DataSourceManagementService {

    List<DataSourceVO> listAll();

    List<DataSourceVO> listForUser(Long userId);

    DataSourceVO updateConfig(Long userId, String code, UpdateDataSourceRequest req);

    boolean testConnectivity(String code);

    DataSourceVO setEnabled(Long userId, String code, boolean enabled, String scope);

    int triggerSync(Long userId, String code, Long projectId, List<String> keywords);

    List<DataSyncLog> recentLogs(String code, int page, int size);

    SourceStatsVO stats();
}
