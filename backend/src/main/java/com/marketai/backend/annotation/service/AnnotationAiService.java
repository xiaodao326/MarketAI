package com.marketai.backend.annotation.service;

import com.marketai.backend.annotation.vo.AiSuggestionVO;

/**
 * 批注 AI 建议与自动共识分析。
 */
public interface AnnotationAiService {

    /**
     * 手动生成 AI 建议：editor 及以上；失败返回 7018。
     */
    AiSuggestionVO suggest(Long userId, Long annotationId);

    /**
     * 评论创建后的自动共识分析：评论数 ≥3 且最后一条不是 AI 评论时触发。
     * <p>异步监听器调用，任何失败只记日志，不向调用方抛出。</p>
     */
    void handleCommentCreated(Long annotationId);
}
