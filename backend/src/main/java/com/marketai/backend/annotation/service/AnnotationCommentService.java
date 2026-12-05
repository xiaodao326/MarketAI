package com.marketai.backend.annotation.service;

import com.marketai.backend.annotation.vo.AnnotationCommentVO;

/**
 * 批注评论服务。
 */
public interface AnnotationCommentService {

    /**
     * 创建评论：viewer 及以上；解析 @ 提及，notify=true 时广播评论与提及事件。
     */
    AnnotationCommentVO create(Long userId, Long annotationId, String content, boolean notify);

    /**
     * 编辑评论：作者或团队 admin。
     */
    AnnotationCommentVO update(Long userId, Long annotationId, Long commentId, String content);

    /**
     * 删除评论：作者或团队 admin。
     */
    void delete(Long userId, Long annotationId, Long commentId);
}
