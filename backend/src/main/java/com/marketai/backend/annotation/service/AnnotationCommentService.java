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
     * 创建 AI 评论：不解析 @ 提及，不发布评论创建事件（避免自动 AI 递归触发），
     * 只广播 {@code ai_comment_added}。
     * <p>调用方负责触发前的角色校验：手动建议要求 editor，自动分析由批注作者触发。</p>
     */
    AnnotationCommentVO createAiComment(Long userId, Long annotationId, String content);

    /**
     * 编辑评论：作者或团队 admin。
     */
    AnnotationCommentVO update(Long userId, Long annotationId, Long commentId, String content);

    /**
     * 删除评论：作者或团队 admin。
     */
    void delete(Long userId, Long annotationId, Long commentId);
}
