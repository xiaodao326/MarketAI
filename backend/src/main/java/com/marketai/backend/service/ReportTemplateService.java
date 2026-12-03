package com.marketai.backend.service;

import com.marketai.backend.dto.report.CreateReportTemplateRequest;
import com.marketai.backend.dto.report.UpdateReportTemplateRequest;
import com.marketai.backend.vo.report.ReportTemplateVO;

import java.util.List;

/**
 * 报告模板服务：所有登录用户可读，写操作由 Controller 校验管理员权限。
 */
public interface ReportTemplateService {

    List<ReportTemplateVO> listTemplates();

    ReportTemplateVO getTemplate(Long id);

    ReportTemplateVO createTemplate(CreateReportTemplateRequest request);

    ReportTemplateVO updateTemplate(Long id, UpdateReportTemplateRequest request);

    void deleteTemplate(Long id);
}
