package com.marketai.backend.annotation.listener;

import com.marketai.backend.annotation.event.AnnotationEvent;
import com.marketai.backend.annotation.ws.AnnotationWebSocketHandler;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 批注事件监听器。
 *
 * <p>业务事务提交后由虚拟线程异步广播到报告 WebSocket：普通事件推送给报告所属团队的 active 成员，
 * 提及事件只定向推送给被提及用户（空列表不发送）。消息统一为
 * {@code {type, actorId, reportId, annotationId, data, timestamp}} 信封。
 * 广播失败只记日志，绝不影响已完成写操作的业务请求。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnnotationEventListener {

    /** 提及消息类型 */
    private static final String TYPE_MENTION = "mention";

    private final AnnotationWebSocketHandler annotationWebSocketHandler;

    @Async("annotationAsyncExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onAnnotationEvent(AnnotationEvent event) {
        if (event == null || event.getReportId() == null) {
            return;
        }
        try {
            broadcast(event);
        } catch (Exception e) {
            log.warn("批注 WebSocket 广播失败: reportId={}, type={}, annotationId={}",
                    event.getReportId(), event.getType(), event.getAnnotationId(), e);
        }
    }

    /**
     * 按事件类型组装消息并广播；提及事件只发给被提及用户。
     */
    private void broadcast(AnnotationEvent event) {
        if (TYPE_MENTION.equals(event.getType())) {
            broadcastMention(event);
            return;
        }
        annotationWebSocketHandler.broadcast(event.getReportId(), buildMessage(event));
    }

    /**
     * 提及通知只发给被提及用户；没有目标用户时不发送，评论事件本身已覆盖广播。
     */
    private void broadcastMention(AnnotationEvent event) {
        List<Long> mentionedUserIds = event.getMentionedUserIds();
        if (mentionedUserIds == null || mentionedUserIds.isEmpty()) {
            return;
        }
        annotationWebSocketHandler.broadcastMention(
                event.getReportId(), mentionedUserIds, buildMessage(event));
    }

    /**
     * 组装统一的 WebSocket 消息信封。
     */
    private Map<String, Object> buildMessage(AnnotationEvent event) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", event.getType());
        message.put("actorId", event.getActorUserId());
        message.put("reportId", event.getReportId());
        message.put("annotationId", event.getAnnotationId());
        message.put("data", event.getData());
        message.put("timestamp", System.currentTimeMillis());
        return message;
    }
}
