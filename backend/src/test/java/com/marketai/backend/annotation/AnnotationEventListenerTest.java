package com.marketai.backend.annotation;

import com.marketai.backend.annotation.event.AnnotationEvent;
import com.marketai.backend.annotation.listener.AnnotationEventListener;
import com.marketai.backend.annotation.ws.AnnotationWebSocketHandler;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 批注事件监听器单元测试：普通事件广播、提及事件定向广播与空提及跳过。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("批注事件监听器")
class AnnotationEventListenerTest {

    @Mock
    private AnnotationWebSocketHandler annotationWebSocketHandler;

    private AnnotationEventListener listener;

    @BeforeEach
    void setUp() {
        listener = new AnnotationEventListener(annotationWebSocketHandler);
    }

    @Test
    @DisplayName("普通事件广播到报告并以统一信封携带字段")
    @SuppressWarnings("unchecked")
    void listenerBroadcastsAnnotationEvent() {
        Map<String, Object> payload = Map.of("id", 9L, "status", "open");
        AnnotationEvent event = AnnotationEvent.builder()
                .reportId(50L)
                .teamId(5L)
                .annotationId(9L)
                .actorUserId(1L)
                .type("comment_added")
                .data(payload)
                .build();

        listener.onAnnotationEvent(event);

        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(annotationWebSocketHandler).broadcast(eq(50L), captor.capture());
        Map<String, Object> message = captor.getValue();
        assertThat(message)
                .containsEntry("type", "comment_added")
                .containsEntry("actorId", 1L)
                .containsEntry("reportId", 50L)
                .containsEntry("annotationId", 9L)
                .containsEntry("data", payload);
        assertThat(message.get("timestamp")).isInstanceOf(Long.class);
        verify(annotationWebSocketHandler, never()).broadcastMention(any(), anyList(), anyMap());
    }

    @Test
    @DisplayName("提及事件只定向广播给被提及用户，空列表不发送")
    @SuppressWarnings("unchecked")
    void mentionActionUsesTargetedBroadcast() {
        Map<String, Object> payload = Map.of("id", 9L, "content", "@张三");
        AnnotationEvent event = AnnotationEvent.builder()
                .reportId(50L)
                .teamId(5L)
                .annotationId(9L)
                .actorUserId(1L)
                .type("mention")
                .data(payload)
                .mentionedUserIds(List.of(2L, 3L))
                .build();

        listener.onAnnotationEvent(event);

        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(annotationWebSocketHandler).broadcastMention(eq(50L), eq(List.of(2L, 3L)), captor.capture());
        Map<String, Object> message = captor.getValue();
        assertThat(message)
                .containsEntry("type", "mention")
                .containsEntry("actorId", 1L)
                .containsEntry("reportId", 50L)
                .containsEntry("annotationId", 9L)
                .containsEntry("data", payload);
        assertThat(message.get("timestamp")).isInstanceOf(Long.class);
        verify(annotationWebSocketHandler, never()).broadcast(any(), anyMap());

        // 空提及列表是 no-op，不再发起定向广播
        AnnotationEvent emptyMention = AnnotationEvent.builder()
                .reportId(50L)
                .type("mention")
                .mentionedUserIds(List.of())
                .build();
        listener.onAnnotationEvent(emptyMention);

        verify(annotationWebSocketHandler, never()).broadcastMention(any(), eq(List.of()), anyMap());
    }
}
