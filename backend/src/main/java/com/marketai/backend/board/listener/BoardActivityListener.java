package com.marketai.backend.board.listener;

import com.marketai.backend.board.event.BoardActivityEvent;
import com.marketai.backend.board.service.ActivityService;
import com.marketai.backend.board.vo.ActivityLogVO;
import com.marketai.backend.board.ws.BoardWebSocketHandler;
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
 * 看板活动监听器。
 * <p>业务事务提交后由虚拟线程异步落库，落库成功后通过 WebSocket 广播：
 * 普通事件携带活动 VO 推送给项目团队 active 成员，提及事件只定向推送给被提及用户。
 * 落库或广播失败都只记日志，绝不影响已完成写操作的业务请求。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BoardActivityListener {

    /** 提及动作标识 */
    private static final String ACTION_MENTIONED = "mentioned";

    /** 提及消息类型 */
    private static final String TYPE_MENTION = "mention";

    private final ActivityService activityService;
    private final BoardWebSocketHandler boardWebSocketHandler;

    @Async("boardAsyncExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onBoardActivity(BoardActivityEvent event) {
        ActivityLogVO activity;
        try {
            activity = activityService.record(event);
        } catch (Exception e) {
            log.error("看板活动落库失败: teamId={}, action={}, entityId={}",
                    event.getTeamId(), event.getAction(), event.getEntityId(), e);
            return;
        }

        // 广播是尽力而为：失败只记日志，活动本身已经落库
        try {
            broadcast(event, activity);
        } catch (Exception e) {
            log.warn("看板活动 WebSocket 广播失败: projectId={}, action={}, entityId={}",
                    event.getProjectId(), event.getAction(), event.getEntityId(), e);
        }
    }

    /**
     * 按事件类型组装消息并广播；缺少项目归属时无法定位项目订阅者，直接跳过。
     */
    private void broadcast(BoardActivityEvent event, ActivityLogVO activity) {
        if (event.getProjectId() == null) {
            return;
        }
        if (ACTION_MENTIONED.equals(event.getAction())) {
            broadcastMention(event);
            return;
        }

        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", event.getWsType());
        message.put("actorId", event.getActorUserId());
        message.put("data", event.getPayload());
        message.put("activity", activity);
        message.put("timestamp", System.currentTimeMillis());
        boardWebSocketHandler.broadcast(event.getProjectId(), message);
    }

    /**
     * 提及通知只发给被提及用户；没有目标用户时不发送，评论事件本身已覆盖活动流。
     */
    private void broadcastMention(BoardActivityEvent event) {
        List<Long> mentionedUserIds = event.getMentionedUserIds();
        if (mentionedUserIds == null || mentionedUserIds.isEmpty()) {
            return;
        }

        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", TYPE_MENTION);
        message.put("actorId", event.getActorUserId());
        message.put("data", event.getPayload());
        message.put("timestamp", System.currentTimeMillis());
        boardWebSocketHandler.broadcastMention(event.getProjectId(), mentionedUserIds, message);
    }
}
