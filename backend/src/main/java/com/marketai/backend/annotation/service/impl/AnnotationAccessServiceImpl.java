package com.marketai.backend.annotation.service.impl;

import com.marketai.backend.annotation.entity.Annotation;
import com.marketai.backend.annotation.mapper.AnnotationMapper;
import com.marketai.backend.annotation.service.AnnotationAccessService;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.Report;
import com.marketai.backend.security.TeamAccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 批注资源权限校验实现。
 */
@Service
@RequiredArgsConstructor
public class AnnotationAccessServiceImpl implements AnnotationAccessService {

    private final AnnotationMapper annotationMapper;
    private final TeamAccessService teamAccessService;

    @Override
    public Annotation requireAnnotation(Long id) {
        Annotation annotation = id == null ? null : annotationMapper.selectById(id);
        if (annotation == null) {
            throw new BusinessException(ResultCode.ANNOTATION_NOT_FOUND);
        }
        return annotation;
    }

    @Override
    public Report requireReport(Long reportId, Role minRole) {
        return teamAccessService.requireReport(reportId, minRole);
    }

    @Override
    public Report requireReportForAnnotation(Long annotationId, Role minRole) {
        Annotation annotation = requireAnnotation(annotationId);
        return requireReport(annotation.getReportId(), minRole);
    }
}
