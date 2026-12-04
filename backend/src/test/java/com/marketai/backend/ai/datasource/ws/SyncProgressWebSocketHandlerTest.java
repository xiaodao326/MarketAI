package com.marketai.backend.ai.datasource.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.dto.SyncProgressMessage;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.mapper.TeamMemberMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("数据源同步进度 WebSocket 处理器单元测试")
@ExtendWith(MockitoExtension.class)
class SyncProgressWebSocketHandlerTest {

    @Mock
    private WebSocketSession user1Session;

    @Mock
    private WebSocketSession user2Session;

    @Mock
    private TeamMemberMapper teamMemberMapper;

    private SyncProgressWebSocketHandler handler;

    @BeforeEach
    void setUp() throws Exception {
        handler = new SyncProgressWebSocketHandler(new ObjectMapper(), teamMemberMapper);
        lenient().when(user1Session.getId()).thenReturn("s1");
        lenient().when(user1Session.getAttributes()).thenReturn(
                Map.of(WebSocketAuthInterceptor.ATTR_USER_ID, 1L));
        lenient().when(user2Session.getId()).thenReturn("s2");
        lenient().when(user2Session.getAttributes()).thenReturn(
                Map.of(WebSocketAuthInterceptor.ATTR_USER_ID, 2L));
        handler.afterConnectionEstablished(user1Session);
        handler.afterConnectionEstablished(user2Session);
    }

    @Test
    @DisplayName("项目级进度只推送给项目所有者")
    void shouldOnlySendToTargetUser() throws Exception {
        handler.broadcastToUser(1L, projectMessage(100L, "AI客服"));

        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(user1Session).sendMessage(captor.capture());
        assertThat(captor.getValue().getPayload()).contains("AI客服").contains("100");
        verify(user2Session, never()).sendMessage(any());
    }

    @Test
    @DisplayName("项目级进度推送给团队 active 成员")
    void shouldBroadcastToActiveTeamMembers() throws Exception {
        when(teamMemberMapper.selectList(any())).thenReturn(List.of(
                TeamMember.builder().teamId(5L).userId(1L).status("active").build()));

        handler.broadcastToTeam(5L, projectMessage(100L, "AI客服"));

        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(user1Session).sendMessage(captor.capture());
        assertThat(captor.getValue().getPayload()).contains("AI客服").contains("100");
        // 非团队成员不接收
        verify(user2Session, never()).sendMessage(any());
    }

    @Test
    @DisplayName("团队无 active 成员时不推送")
    void shouldNotBroadcastWhenTeamHasNoActiveMember() throws Exception {
        when(teamMemberMapper.selectList(any())).thenReturn(List.of());

        handler.broadcastToTeam(5L, projectMessage(100L, "AI客服"));

        verify(user1Session, never()).sendMessage(any());
        verify(user2Session, never()).sendMessage(any());
    }

    @Test
    @DisplayName("聚合事件广播给所有已认证连接")
    void shouldBroadcastAggregateToAll() throws Exception {
        handler.broadcast(SyncProgressMessage.builder()
                .type("sync_started")
                .sourceCode("weibo")
                .processed(0)
                .total(10)
                .status("running")
                .build());

        verify(user1Session).sendMessage(any());
        verify(user2Session).sendMessage(any());
    }

    @Test
    @DisplayName("包含项目或关键词的消息不允许走全量广播")
    void shouldDropTenantMessageFromAggregateBroadcast() throws Exception {
        handler.broadcast(projectMessage(100L, "AI客服"));

        verify(user1Session, never()).sendMessage(any());
        verify(user2Session, never()).sendMessage(any());
    }

    @Test
    @DisplayName("userId 为空时不做任何推送")
    void shouldDoNothingWhenTargetUserMissing() throws Exception {
        handler.broadcastToUser(null, projectMessage(100L, "AI客服"));

        verify(user1Session, never()).sendMessage(any());
        verify(user2Session, never()).sendMessage(any());
    }

    @Test
    @DisplayName("用户断开后不再接收消息")
    void shouldRemoveClosedSession() throws Exception {
        handler.afterConnectionClosed(user1Session, null);

        handler.broadcastToUser(1L, projectMessage(100L, "AI客服"));

        verify(user1Session, never()).sendMessage(any());
    }

    private SyncProgressMessage projectMessage(Long projectId, String keyword) {
        return SyncProgressMessage.builder()
                .type("sync_progress")
                .sourceCode("weibo")
                .projectId(projectId)
                .keyword(keyword)
                .processed(1)
                .total(1)
                .status("running")
                .build();
    }
}
