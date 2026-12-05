package com.marketai.backend.board.event;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * 看板活动事件。
 * <p>Service 写操作成功后发布；监听器负责异步落库为 activity_logs 并通过 WebSocket 推送，
 * 因此事件本身携带了落库与广播所需的全部字段。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BoardActivityEvent {

    private Long teamId;

    private Long projectId;

    private Long actorUserId;

    private Long entityId;

    /** user/ai/system */
    private String actorType;

    /** created/updated/completed/assigned/moved/commented/deleted/mentioned */
    private String action;

    /** 本阶段为 task */
    private String entityType;

    /** WebSocket 消息类型，如 task_created/task_updated */
    private String wsType;

    /** 提及摘要，用于 mention 消息 */
    private String mentionExcerpt;

    /** 活动元数据，如 title/status/oldStatus/newStatus */
    private Map<String, Object> metadata;

    /** WebSocket 广播的业务负载 */
    private Object payload;

    /** 被提及用户 ID，作者自己不在其中 */
    private List<Long> mentionedUserIds;
}
