package com.marketai.backend.annotation.service;

import com.marketai.backend.annotation.entity.Annotation;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.Report;

/**
 * 批注资源权限校验：先定位批注/报告, 再交给 TeamAccessService 校验团队与角色。
 */
public interface AnnotationAccessService {

    /**
     * 加载批注，不存在时抛出 7015。
     */
    Annotation requireAnnotation(Long id);

    /**
     * 校验报告存在且属于当前团队，角色不低于 minRole。
     */
    Report requireReport(Long reportId, Role minRole);

    /**
     * 加载批注所属报告并校验团队与角色。
     */
    Report requireReportForAnnotation(Long annotationId, Role minRole);
}
