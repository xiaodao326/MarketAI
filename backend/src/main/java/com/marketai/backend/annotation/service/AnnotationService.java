package com.marketai.backend.annotation.service;

import com.marketai.backend.annotation.dto.CreateAnnotationRequest;
import com.marketai.backend.annotation.vo.AnnotationVO;

import java.util.List;

/**
 * 报告批注服务。
 */
public interface AnnotationService {

    /**
     * 查看报告的全部批注及其评论，要求当前团队 viewer 及以上。
     */
    List<AnnotationVO> list(Long reportId);

    /**
     * 获取单条批注及其评论，要求当前团队 viewer 及以上；不存在返回 7015。
     */
    AnnotationVO get(Long annotationId);

    /**
     * 创建批注：要求当前团队 viewer 及以上，可选附带首条评论。
     */
    AnnotationVO create(Long userId, Long reportId, CreateAnnotationRequest request);

    /**
     * 更新批注状态：仅 open/resolved，要求 editor 及以上。
     */
    AnnotationVO updateStatus(Long userId, Long annotationId, String status);

    /**
     * 删除批注及其评论，要求 editor 及以上。
     */
    void delete(Long userId, Long annotationId);

    /**
     * 标记批注已解决，幂等；要求 editor 及以上。
     */
    AnnotationVO resolve(Long userId, Long annotationId);
}
