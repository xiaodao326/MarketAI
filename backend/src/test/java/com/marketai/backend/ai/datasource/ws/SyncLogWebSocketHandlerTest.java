package com.marketai.backend.ai.datasource.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.marketai.backend.ai.datasource.event.SyncLogCreatedEvent;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.entity.DataSyncLog;
import com.marketai.backend.mapper.DataSourceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("同步日志 WebSocket 处理器单元测试")
@ExtendWith(MockitoExtension.class)
class SyncLogWebSocketHandlerTest {

    @Mock
    private WebSocketSession adminSession;

    @Mock
    private WebSocketSession normalSession;

    @Mock
    private DataSourceMapper dataSourceMapper;

    private SyncLogWebSocketHandler handler;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        handler = new SyncLogWebSocketHandler(objectMapper, dataSourceMapper);
        lenient().when(adminSession.getId()).thenReturn("admin");
        lenient().when(adminSession.getAttributes())
                .thenReturn(Map.of(WebSocketAuthInterceptor.ATTR_IS_ADMIN, Boolean.TRUE));
        lenient().when(normalSession.getId()).thenReturn("normal");
        lenient().when(normalSession.getAttributes())
                .thenReturn(Map.of(WebSocketAuthInterceptor.ATTR_IS_ADMIN, Boolean.FALSE));
        handler.afterConnectionEstablished(adminSession);
        handler.afterConnectionEstablished(normalSession);
    }

    @Test
    @DisplayName("只向管理员会话推送日志，并补齐数据源编码与名称")
    void shouldSendOnlyToAdminSessionWithEnrichedSource() throws Exception {
        when(dataSourceMapper.selectById(3L))
                .thenReturn(DataSourceInfo.builder().id(3L).code("weibo").name("微博热搜").build());

        handler.onSyncLogCreated(new SyncLogCreatedEvent(sampleLog()));

        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(adminSession).sendMessage(captor.capture());
        String payload = captor.getValue().getPayload();
        assertThat(payload)
                .contains("\"id\":101")
                .contains("\"sourceId\":3")
                .contains("\"sourceCode\":\"weibo\"")
                .contains("\"sourceName\":\"微博热搜\"")
                .contains("\"projectId\":12")
                .contains("\"syncType\":\"scheduled\"")
                .contains("\"status\":\"success\"")
                .contains("\"recordsCount\":14")
                .contains("\"durationMs\":820");
        verify(normalSession, never()).sendMessage(any());
    }

    @Test
    @DisplayName("数据源不存在时仍推送，编码与名称为空")
    void shouldSendWhenSourceMissing() throws Exception {
        when(dataSourceMapper.selectById(3L)).thenReturn(null);

        handler.onSyncLogCreated(new SyncLogCreatedEvent(sampleLog()));

        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(adminSession).sendMessage(captor.capture());
        assertThat(captor.getValue().getPayload())
                .contains("\"sourceCode\":null")
                .contains("\"sourceName\":null");
    }

    @Test
    @DisplayName("发送失败时移除会话且不抛出异常")
    void shouldRemoveSessionWhenSendFails() throws Exception {
        doThrow(new IOException("发送失败")).when(adminSession).sendMessage(any());

        assertThatCode(() -> {
            handler.onSyncLogCreated(new SyncLogCreatedEvent(sampleLog()));
            handler.onSyncLogCreated(new SyncLogCreatedEvent(sampleLog()));
        }).doesNotThrowAnyException();

        // 第一次发送失败后会话已被移除，第二次不会再尝试发送
        verify(adminSession, times(1)).sendMessage(any());
    }

    @Test
    @DisplayName("连接关闭后不再推送")
    void shouldNotSendAfterConnectionClosed() throws Exception {
        handler.afterConnectionClosed(adminSession, null);

        handler.onSyncLogCreated(new SyncLogCreatedEvent(sampleLog()));

        verify(adminSession, never()).sendMessage(any());
    }

    @Test
    @DisplayName("事件日志为空时忽略")
    void shouldIgnoreEventWithoutLog() throws Exception {
        handler.onSyncLogCreated(new SyncLogCreatedEvent(null));

        verify(adminSession, never()).sendMessage(any());
        verify(normalSession, never()).sendMessage(any());
    }

    private DataSyncLog sampleLog() {
        return DataSyncLog.builder()
                .id(101L)
                .sourceId(3L)
                .projectId(12L)
                .syncType("scheduled")
                .status("success")
                .recordsCount(14)
                .durationMs(820)
                .startedAt(LocalDateTime.of(2026, 12, 3, 10, 0))
                .completedAt(LocalDateTime.of(2026, 12, 3, 10, 0, 1))
                .build();
    }
}
