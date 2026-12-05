package com.marketai.backend.annotation.event;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 批注评论创建事件，供自动 AI 共识分析监听器消费。
 * <p>与 {@link AnnotationEvent} 分开：AI 分析只需要批注 ID，且由独立监听器异步处理。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnnotationCommentCreatedEvent {

    private Long annotationId;
}
