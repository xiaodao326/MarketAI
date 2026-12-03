package com.marketai.backend.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.dto.report.CreateReportTemplateRequest;
import com.marketai.backend.dto.report.UpdateReportTemplateRequest;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.ReportTemplate;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.ReportTemplateMapper;
import com.marketai.backend.service.ReportTemplateService;
import com.marketai.backend.service.report.ReportBlockValidator;
import com.marketai.backend.vo.report.ReportTemplateVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;

/**
 * 报告模板服务实现。
 */
@Service
@RequiredArgsConstructor
public class ReportTemplateServiceImpl extends ServiceImpl<ReportTemplateMapper, ReportTemplate>
        implements ReportTemplateService {

    /** 内置模板编码：可修改，但不可删除。 */
    private static final Set<String> BUILTIN_TEMPLATE_CODES = Set.of(
            "full_analysis", "investor_brief", "competitor_quickview");

    private final ReportMapper reportMapper;
    private final ReportBlockValidator validator;

    @Override
    public List<ReportTemplateVO> listTemplates() {
        return list(new LambdaQueryWrapper<ReportTemplate>().orderByAsc(ReportTemplate::getId))
                .stream()
                .map(this::toVO)
                .toList();
    }

    @Override
    public ReportTemplateVO getTemplate(Long id) {
        return toVO(getExisting(id));
    }

    @Override
    public ReportTemplateVO createTemplate(CreateReportTemplateRequest request) {
        // 防御性 trim：@Pattern 已在 Controller 层拒绝带空白的编码，此处仅做归一化
        String code = request.getCode() == null ? null : request.getCode().trim();
        String name = request.getName() == null ? null : request.getName().trim();
        if (name == null || name.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR.getCode(), "模板名称不能为空");
        }

        long existing = count(new LambdaQueryWrapper<ReportTemplate>()
                .eq(ReportTemplate::getCode, code));
        if (existing > 0) {
            throw new BusinessException(ResultCode.REPORT_TEMPLATE_CODE_EXISTS);
        }

        ReportTemplate template = ReportTemplate.builder()
                .code(code)
                .name(name)
                .description(request.getDescription())
                .pageCount(request.getPageCount() != null ? request.getPageCount() : 1)
                .defaultBlocks(validator.writeBlocks(request.getDefaultBlocks()))
                .thumbnailUrl(request.getThumbnailUrl())
                .isPremium(request.getIsPremium() != null ? request.getIsPremium() : false)
                .build();
        baseMapper.insert(template);
        return toVO(template);
    }

    @Override
    public ReportTemplateVO updateTemplate(Long id, UpdateReportTemplateRequest request) {
        ReportTemplate template = getExisting(id);
        // code 不可修改，更新请求也不包含该字段
        if (request.getName() != null) {
            String name = request.getName().trim();
            if (name.isEmpty()) {
                throw new BusinessException(ResultCode.PARAM_ERROR.getCode(), "模板名称不能为空");
            }
            template.setName(name);
        }
        if (request.getDescription() != null) {
            template.setDescription(request.getDescription());
        }
        if (request.getPageCount() != null) {
            template.setPageCount(request.getPageCount());
        }
        if (request.getDefaultBlocks() != null) {
            template.setDefaultBlocks(validator.writeBlocks(request.getDefaultBlocks()));
        }
        if (request.getThumbnailUrl() != null) {
            template.setThumbnailUrl(request.getThumbnailUrl());
        }
        if (request.getIsPremium() != null) {
            template.setIsPremium(request.getIsPremium());
        }
        updateById(template);
        return toVO(getById(id));
    }

    @Override
    public void deleteTemplate(Long id) {
        ReportTemplate template = getExisting(id);
        if (BUILTIN_TEMPLATE_CODES.contains(template.getCode())) {
            throw new BusinessException(ResultCode.REPORT_TEMPLATE_BUILTIN_DELETE);
        }
        long referenced = reportMapper.selectCount(new LambdaQueryWrapper<Report>()
                .eq(Report::getTemplateCode, template.getCode()));
        if (referenced > 0) {
            throw new BusinessException(ResultCode.REPORT_TEMPLATE_IN_USE);
        }
        baseMapper.deleteById(id);
    }

    /** 查询模板，不存在时抛出 7003。 */
    private ReportTemplate getExisting(Long id) {
        ReportTemplate template = getById(id);
        if (template == null) {
            throw new BusinessException(ResultCode.REPORT_TEMPLATE_NOT_FOUND);
        }
        return template;
    }

    private ReportTemplateVO toVO(ReportTemplate template) {
        return ReportTemplateVO.builder()
                .id(template.getId())
                .code(template.getCode())
                .name(template.getName())
                .description(template.getDescription())
                .pageCount(template.getPageCount())
                .defaultBlocks(validator.parseBlocks(template.getDefaultBlocks()))
                .thumbnailUrl(template.getThumbnailUrl())
                .isPremium(template.getIsPremium())
                .createdAt(template.getCreatedAt())
                .updatedAt(template.getUpdatedAt())
                .build();
    }
}
