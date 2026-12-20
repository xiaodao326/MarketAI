package com.marketai.backend.service;

import com.marketai.backend.dto.datasource.CrawlPreviewVO;
import com.marketai.backend.dto.datasource.CsvImportVO;
import com.marketai.backend.dto.datasource.DataSourceVO;
import com.marketai.backend.dto.datasource.SourceStatsVO;
import com.marketai.backend.dto.datasource.UpdateDataSourceRequest;
import com.marketai.backend.entity.DataSyncLog;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface DataSourceManagementService {

    List<DataSourceVO> listAll();

    List<DataSourceVO> listForUser(Long userId);

    DataSourceVO updateConfig(Long userId, String code, UpdateDataSourceRequest req);

    boolean testConnectivity(Long userId, String code);

    DataSourceVO setEnabled(Long userId, String code, boolean enabled, String scope);

    int triggerSync(Long userId, String code, Long projectId, List<String> keywords);

    CrawlPreviewVO previewCrawl(Long userId, String code, String keyword, int days);

    CsvImportVO importCsv(Long userId, Long projectId, MultipartFile file);

    String csvTemplate();

    List<DataSyncLog> recentLogs(String code, int page, int size);

    SourceStatsVO stats();
}
