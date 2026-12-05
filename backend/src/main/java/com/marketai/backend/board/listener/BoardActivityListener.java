package com.marketai.backend.board.listener;

import com.marketai.backend.board.event.BoardActivityEvent;
import com.marketai.backend.board.service.ActivityService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 看板活动监听器。
 * <p>业务事务提交后由虚拟线程异步落库；本阶段只记录活动流，不广播 WebSocket。
 * 记录失败只记日志，绝不影响已完成写操作的业务请求。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BoardActivityListener {

    private final ActivityService activityService;

    @Async("boardAsyncExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onBoardActivity(BoardActivityEvent event) {
        try {
            activityService.record(event);
        } catch (Exception e) {
            log.error("看板活动落库失败: teamId={}, action={}, entityId={}",
                    event.getTeamId(), event.getAction(), event.getEntityId(), e);
        }
    }
}
