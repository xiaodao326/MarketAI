package com.marketai.backend.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.dto.report.CreateReportRequest;
import com.marketai.backend.dto.report.UpdateReportRequest;
import com.marketai.backend.entity.Project;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.ReportTemplate;
import com.marketai.backend.mapper.ProjectMapper;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.ReportTemplateMapper;
import com.marketai.backend.service.ReportService;
import com.marketai.backend.service.report.ReportBlockValidator;
import com.marketai.backend.vo.report.ReportSummaryVO;
import com.marketai.backend.vo.report.ReportVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 报告服务实现：CRUD、归属校验与版本自增。
 * <p>版本号每次成功更新 +1；归档不改变版本号；列表默认排除已归档报告。</p>
 */
@Service
@RequiredArgsConstructor
public class ReportServiceImpl extends ServiceImpl<ReportMapper, Report> implements ReportService {

    /** 列表每页最大条数 */
    private static final int MAX_PAGE_SIZE = 100;

    private static final String DEFAULT_STATUS = "draft";
    private static final String ARCHIVED_STATUS = "archived";
    private static final String DEFAULT_SHARE_PERMISSION = "view";

    private final ProjectMapper projectMapper;
    private final ReportTemplateMapper reportTemplateMapper;
    private final ReportBlockValidator blockValidator;

    @Override
    public ReportVO create(Long userId, CreateReportRequest request) {
        // 校验项目存在且属于当前用户
        Project project = projectMapper.selectById(request.getProjectId());
        if (project == null) {
            throw new BusinessException(ResultCode.PROJECT_NOT_FOUND);
        }
        if (!project.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.PROJECT_FORBIDDEN);
        }

        String templateCode = blankToNull(request.getTemplateCode());
        ReportTemplate template = templateCode != null ? requireTemplate(templateCode) : null;

        // 未传 blocks 时复制模板默认内容；显式空列表不复制
        String blocksJson;
        if (request.getBlocks() == null && template != null) {
            blocksJson = blockValidator.writeBlocks(
                    blockValidator.parseBlocks(template.getDefaultBlocks()));
        } else {
            blocksJson = blockValidator.writeBlocks(request.getBlocks());
        }

        Report report = Report.builder()
                .userId(userId)
                .projectId(request.getProjectId())
                .title(request.getTitle())
                .templateCode(templateCode)
                .description(request.getDescription())
                .coverConfig(blockValidator.writeCoverConfig(request.getCoverConfig()))
                .blocks(blocksJson)
                .settings(blockValidator.writeSettings(request.getSettings()))
                .status(isNotBlank(request.getStatus()) ? request.getStatus() : DEFAULT_STATUS)
                .sharePermission(DEFAULT_SHARE_PERMISSION)
                .version(1)
                .build();
        baseMapper.insert(report);
        // 与项目服务一致：创建响应不重新查库，createdAt/updatedAt 可能为 null
        return toVO(report);
    }

    @Override
    public Page<ReportSummaryVO> list(Long userId, int page, int size, Long projectId,
                                      String status, String keyword, String templateCode) {
        int current = Math.max(page, 1);
        int pageSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);

        LambdaQueryWrapper<Report> wrapper = new LambdaQueryWrapper<Report>()
                .eq(Report::getUserId, userId)
                .eq(projectId != null, Report::getProjectId, projectId)
                .eq(isNotBlank(templateCode), Report::getTemplateCode, templateCode)
                .eq(isNotBlank(status), Report::getStatus, status)
                // 未显式筛选状态时排除已归档
                .ne(!isNotBlank(status), Report::getStatus, ARCHIVED_STATUS)
                .and(isNotBlank(keyword), w -> w
                        .like(Report::getTitle, keyword)
                        .or()
                        .like(Report::getDescription, keyword))
                .orderByDesc(Report::getUpdatedAt);

        Page<Report> pageResult = page(new Page<>(current, pageSize), wrapper);

        Page<ReportSummaryVO> voPage = new Page<>(
                pageResult.getCurrent(), pageResult.getSize(), pageResult.getTotal());
        voPage.setRecords(pageResult.getRecords().stream()
                .map(this::toSummaryVO)
                .toList());
        return voPage;
    }

    @Override
    public ReportVO getDetail(Long userId, Long reportId) {
        return toVO(getAndCheckOwnership(userId, reportId));
    }

    @Override
    public ReportVO update(Long userId, Long reportId, UpdateReportRequest request) {
        Report report = getAndCheckOwnership(userId, reportId);

        if (request.getTitle() != null) {
            String title = request.getTitle().trim();
            if (title.isEmpty()) {
                throw new BusinessException(ResultCode.PARAM_ERROR.getCode(), "报告标题不能为空");
            }
            report.setTitle(title);
        }
        if (request.getDescription() != null) {
            String description = request.getDescription().trim();
            report.setDescription(description.isEmpty() ? null : description);
        }
        if (request.getTemplateCode() != null) {
            String templateCode = blankToNull(request.getTemplateCode().trim());
            if (templateCode != null) {
                requireTemplate(templateCode);
            }
            report.setTemplateCode(templateCode);
        }
        if (request.getCoverConfig() != null) {
            report.setCoverConfig(blockValidator.writeCoverConfig(request.getCoverConfig()));
        }
        if (request.getSettings() != null) {
            report.setSettings(blockValidator.writeSettings(request.getSettings()));
        }
        if (request.getBlocks() != null) {
            report.setBlocks(blockValidator.writeBlocks(request.getBlocks()));
        }
        if (request.getStatus() != null) {
            report.setStatus(request.getStatus());
        }

        report.setVersion(report.getVersion() + 1);
        // updated_at 由数据库 ON UPDATE CURRENT_TIMESTAMP 维护（实体上为 FieldStrategy.NEVER）
        updateById(report);
        return toVO(getById(reportId));
    }

    @Override
    public void archive(Long userId, Long reportId) {
        Report report = getAndCheckOwnership(userId, reportId);
        if (ARCHIVED_STATUS.equals(report.getStatus())) {
            return;
        }
        report.setStatus(ARCHIVED_STATUS);
        // 归档即关闭分享，已有分享链接访问统一返回 7008
        report.setShareToken(null);
        report.setSharePassword(null);
        report.setSharePermission(DEFAULT_SHARE_PERMISSION);
        // 归档同样由数据库刷新 updated_at，保证列表按最近操作排序
        updateById(report);
    }

    /** 查询报告并校验归属，不存在返回 7001、非本人返回 7002。 */
    private Report getAndCheckOwnership(Long userId, Long reportId) {
        Report report = getById(reportId);
        if (report == null) {
            throw new BusinessException(ResultCode.REPORT_NOT_FOUND);
        }
        if (!report.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.REPORT_FORBIDDEN);
        }
        return report;
    }

    /** 按编码查询模板，不存在返回 7003。 */
    private ReportTemplate requireTemplate(String code) {
        ReportTemplate template = reportTemplateMapper.selectOne(
                new LambdaQueryWrapper<ReportTemplate>().eq(ReportTemplate::getCode, code));
        if (template == null) {
            throw new BusinessException(ResultCode.REPORT_TEMPLATE_NOT_FOUND);
        }
        return template;
    }

    private ReportVO toVO(Report report) {
        return ReportVO.builder()
                .id(report.getId())
                .userId(report.getUserId())
                .projectId(report.getProjectId())
                .title(report.getTitle())
                .templateCode(report.getTemplateCode())
                .description(report.getDescription())
                .coverConfig(blockValidator.readCoverConfig(report.getCoverConfig()))
                .blocks(blockValidator.parseBlocks(report.getBlocks()))
                .settings(blockValidator.readSettings(report.getSettings()))
                .status(report.getStatus())
                .shareToken(report.getShareToken())
                .sharePermission(report.getSharePermission())
                .hasSharePassword(report.getSharePassword() != null)
                .version(report.getVersion())
                .createdAt(report.getCreatedAt())
                .updatedAt(report.getUpdatedAt())
                .build();
    }

    private ReportSummaryVO toSummaryVO(Report report) {
        return ReportSummaryVO.builder()
                .id(report.getId())
                .userId(report.getUserId())
                .projectId(report.getProjectId())
                .title(report.getTitle())
                .description(report.getDescription())
                .templateCode(report.getTemplateCode())
                .status(report.getStatus())
                .version(report.getVersion())
                .createdAt(report.getCreatedAt())
                .updatedAt(report.getUpdatedAt())
                .build();
    }

    /** 空白字符串归一化为 null。 */
    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private boolean isNotBlank(String value) {
        return value != null && !value.isBlank();
    }
}
