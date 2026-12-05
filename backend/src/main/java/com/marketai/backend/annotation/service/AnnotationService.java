package com.marketai.backend.annotation.service;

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
}
