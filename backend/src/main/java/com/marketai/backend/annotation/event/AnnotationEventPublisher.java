package com.marketai.backend.annotation.event;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 批注事件发布器。
 * <p>薄封装 Spring {@link ApplicationEventPublisher}，便于 Service 单测用 Mockito 替换。</p>
 */
@Component
@RequiredArgsConstructor
public class AnnotationEventPublisher {

    private final ApplicationEventPublisher eventPublisher;

    public void publish(AnnotationEvent event) {
        eventPublisher.publishEvent(event);
    }
}
