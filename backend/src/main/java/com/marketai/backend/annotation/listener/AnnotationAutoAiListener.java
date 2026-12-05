package com.marketai.backend.annotation.listener;

import com.marketai.backend.annotation.event.AnnotationCommentCreatedEvent;
import com.marketai.backend.annotation.service.AnnotationAiService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 批注评论创建后的自动 AI 共识分析监听器。
 * <p>评论事务提交后由虚拟线程异步执行；AI 分析失败只记日志，不影响已经完成的评论写入。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnnotationAutoAiListener {

    private final AnnotationAiService annotationAiService;

    @Async("annotationAsyncExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onCommentCreated(AnnotationCommentCreatedEvent event) {
        if (event == null || event.getAnnotationId() == null) {
            return;
        }
        try {
            annotationAiService.handleCommentCreated(event.getAnnotationId());
        } catch (Exception e) {
            log.warn("自动 AI 共识分析监听失败: annotationId={}, 原因={}",
                    event.getAnnotationId(), e.getMessage(), e);
        }
    }
}
