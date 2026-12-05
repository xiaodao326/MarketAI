package com.marketai.backend.board.event;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 看板活动事件发布器。
 * <p>薄封装 Spring {@link ApplicationEventPublisher}，便于 Service 单测用 Mockito 替换。</p>
 */
@Component
@RequiredArgsConstructor
public class BoardActivityPublisher {

    /** 操作者类型：真实用户 */
    public static final String ACTOR_TYPE_USER = "user";

    /** 本阶段活动实体类型：任务 */
    public static final String ENTITY_TYPE_TASK = "task";

    private final ApplicationEventPublisher eventPublisher;

    public void publish(BoardActivityEvent event) {
        eventPublisher.publishEvent(event);
    }
}
