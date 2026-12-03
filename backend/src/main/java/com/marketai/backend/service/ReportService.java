package com.marketai.backend.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.marketai.backend.dto.report.CreateReportRequest;
import com.marketai.backend.dto.report.UpdateReportRequest;
import com.marketai.backend.vo.report.ReportSummaryVO;
import com.marketai.backend.vo.report.ReportVO;

/**
 * 报告服务：报告按用户隔离，删除即归档。
 */
public interface ReportService {

    ReportVO create(Long userId, CreateReportRequest request);

    Page<ReportSummaryVO> list(Long userId, int page, int size, Long projectId,
                               String status, String keyword, String templateCode);

    ReportVO getDetail(Long userId, Long reportId);

    ReportVO update(Long userId, Long reportId, UpdateReportRequest request);

    void archive(Long userId, Long reportId);
}
