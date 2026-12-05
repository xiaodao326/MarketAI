package com.marketai.backend.board;

import com.marketai.backend.board.event.BoardActivityEvent;
import com.marketai.backend.board.listener.BoardActivityListener;
import com.marketai.backend.board.service.ActivityService;
import com.marketai.backend.board.vo.ActivityLogVO;
import com.marketai.backend.board.ws.BoardWebSocketHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 看板活动监听器单元测试：记录异常吞掉、落库后广播与提及定向推送。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("看板活动监听器")
class BoardActivityListenerTest {

    @Mock
    private ActivityService activityService;

    @Mock
    private BoardWebSocketHandler boardWebSocketHandler;

    private BoardActivityListener listener;

    @BeforeEach
    void setUp() {
        listener = new BoardActivityListener(activityService, boardWebSocketHandler);
    }

    @Test
    @DisplayName("活动落库失败时只记日志，不向调用方抛出且不广播")
    void listenerSwallowsRecordFailure() {
        BoardActivityEvent event = BoardActivityEvent.builder()
                .teamId(10L)
                .projectId(100L)
                .actorUserId(1L)
                .entityId(50L)
                .action("updated")
                .build();
        doThrow(new RuntimeException("数据库异常")).when(activityService).record(event);

        assertThatCode(() -> listener.onBoardActivity(event)).doesNotThrowAnyException();
        verify(activityService).record(event);
        verifyNoInteractions(boardWebSocketHandler);
    }

    @Test
    @DisplayName("记录成功后按 wsType 广播并携带活动 VO")
    @SuppressWarnings("unchecked")
    void listenerBroadcastsRecordedActivity() {
        ActivityLogVO activity = ActivityLogVO.builder().id(9L).build();
        Map<String, Object> payload = Map.of("id", 50L, "title", "任务");
        BoardActivityEvent event = BoardActivityEvent.builder()
                .teamId(10L)
                .projectId(100L)
                .actorUserId(1L)
                .entityId(50L)
                .actorType("user")
                .action("created")
                .entityType("task")
                .wsType("task_created")
                .metadata(Map.of("title", "任务"))
                .payload(payload)
                .build();
        when(activityService.record(event)).thenReturn(activity);

        listener.onBoardActivity(event);

        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(boardWebSocketHandler).broadcast(eq(100L), captor.capture());
        Map<String, Object> message = captor.getValue();
        assertThat(message)
                .containsEntry("type", "task_created")
                .containsEntry("actorId", 1L)
                .containsEntry("data", payload)
                .containsEntry("activity", activity);
        assertThat(message.get("timestamp")).isInstanceOf(Long.class);
        verify(boardWebSocketHandler, never()).broadcastMention(any(), anyList(), anyMap());
    }

    @Test
    @DisplayName("提及事件只定向广播给被提及用户，不触发普通广播")
    @SuppressWarnings("unchecked")
    void listenerSendsMentionToMentionedUsers() {
        ActivityLogVO activity = ActivityLogVO.builder().id(9L).build();
        Map<String, Object> payload = Map.of(
                "taskId", 50L, "title", "任务", "excerpt", "@张三 请看一下");
        BoardActivityEvent event = BoardActivityEvent.builder()
                .teamId(10L)
                .projectId(100L)
                .actorUserId(1L)
                .entityId(50L)
                .actorType("user")
                .action("mentioned")
                .entityType("task")
                .wsType("mention")
                .payload(payload)
                .mentionedUserIds(List.of(2L, 3L))
                .build();
        when(activityService.record(event)).thenReturn(activity);

        listener.onBoardActivity(event);

        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(boardWebSocketHandler).broadcastMention(eq(100L), eq(List.of(2L, 3L)), captor.capture());
        Map<String, Object> message = captor.getValue();
        assertThat(message)
                .containsEntry("type", "mention")
                .containsEntry("actorId", 1L)
                .containsEntry("data", payload);
        assertThat(message.get("timestamp")).isInstanceOf(Long.class);
        verify(boardWebSocketHandler, never()).broadcast(any(), anyMap());
    }

    @Test
    @DisplayName("提及用户为空时不发送任何消息")
    void listenerSkipsMentionWhenNoTargets() {
        BoardActivityEvent event = BoardActivityEvent.builder()
                .teamId(10L)
                .projectId(100L)
                .actorUserId(1L)
                .entityId(50L)
                .action("mentioned")
                .wsType("mention")
                .mentionedUserIds(List.of())
                .build();
        when(activityService.record(event)).thenReturn(ActivityLogVO.builder().id(9L).build());

        listener.onBoardActivity(event);

        verify(boardWebSocketHandler, never()).broadcast(any(), anyMap());
        verify(boardWebSocketHandler, never()).broadcastMention(any(), anyList(), anyMap());
    }
}
