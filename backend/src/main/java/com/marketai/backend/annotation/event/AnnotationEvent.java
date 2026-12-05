package com.marketai.backend.annotation.event;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 批注领域事件。
 * <p>Service 写操作成功后发布，监听器在 {@code AFTER_COMMIT} 后异步广播到 WebSocket；
 * 事件携带广播所需的全部字段，{@code data} 为对应的 VO 或删除摘要。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnnotationEvent {

    private Long reportId;

    private Long teamId;

    private Long annotationId;

    private Long actorUserId;

    /** annotation_created/annotation_updated/annotation_deleted/comment_added/... */
    private String type;

    /** WebSocket 广播负载 */
    private Object data;

    /** 被提及用户 ID；通知列表排除作者 */
    private List<Long> mentionedUserIds;
}
