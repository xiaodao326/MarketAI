package com.marketai.backend.annotation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.ws.WebSocketAuthInterceptor;
import com.marketai.backend.annotation.ws.AnnotationHandshakeInterceptor;
import com.marketai.backend.annotation.ws.AnnotationWebSocketHandler;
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

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 批注 WebSocket 处理器单元测试：按报告分组、active 成员实时校验与提及定向推送。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("批注 WebSocket 处理器")
class AnnotationWebSocketHandlerTest {

    @Mock
    private TeamMemberMapper teamMemberMapper;

    private AnnotationWebSocketHandler handler;

    @BeforeEach
    void setUp() {
        handler = new AnnotationWebSocketHandler(new ObjectMapper(), teamMemberMapper);
    }

    @Test
    @DisplayName("只推送给同报告且仍为 active 成员的会话")
    void broadcastOnlyToReportAndActiveMembers() throws Exception {
        WebSocketSession member = register("s1", 50L, 5L, 1L);
        WebSocketSession nonMember = register("s2", 50L, 5L, 2L);
        WebSocketSession otherReport = register("s3", 60L, 5L, 1L);
        when(teamMemberMapper.selectList(any())).thenReturn(List.of(member(5L, 1L)));

        handler.broadcast(50L, Map.of("type", "annotation_created"));

        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(member).sendMessage(captor.capture());
        assertThat(captor.getValue().getPayload()).contains("\"type\":\"annotation_created\"");
        verify(nonMember, never()).sendMessage(any());
        verify(otherReport, never()).sendMessage(any());
    }

    @Test
    @DisplayName("成员被移除后即使连接仍在也不再接收消息")
    void broadcastSkipsRemovedMembers() throws Exception {
        WebSocketSession removed = register("s1", 50L, 5L, 1L);
        WebSocketSession remained = register("s2", 50L, 5L, 3L);
        // 广播前重新查询到的 active 成员只剩 user 3
        when(teamMemberMapper.selectList(any())).thenReturn(List.of(member(5L, 3L)));

        handler.broadcast(50L, Map.of("type", "annotation_updated"));

        verify(removed, never()).sendMessage(any());
        verify(remained).sendMessage(any());
    }

    @Test
    @DisplayName("提及消息只推送给被提及的成员")
    void broadcastMentionTargetsOnlyMentionedUsers() throws Exception {
        WebSocketSession user1 = register("s1", 50L, 5L, 1L);
        WebSocketSession user2 = register("s2", 50L, 5L, 2L);
        WebSocketSession user3 = register("s3", 50L, 5L, 3L);
        when(teamMemberMapper.selectList(any())).thenReturn(List.of(
                member(5L, 1L), member(5L, 2L), member(5L, 3L)));

        handler.broadcastMention(50L, List.of(1L, 2L), Map.of("type", "mention"));

        verify(user1).sendMessage(any());
        verify(user2).sendMessage(any());
        verify(user3, never()).sendMessage(any());
    }

    @Test
    @DisplayName("团队没有 active 成员时不发送任何消息")
    void emptyActiveMembersSendsNothing() throws Exception {
        WebSocketSession session = register("s1", 50L, 5L, 1L);
        when(teamMemberMapper.selectList(any())).thenReturn(List.of());

        handler.broadcast(50L, Map.of("type", "annotation_created"));

        verify(session, never()).sendMessage(any());
    }

    @Test
    @DisplayName("会话缺少团队属性时 fail closed，不发送也不查询成员")
    void nullTeamIdSendsNothing() throws Exception {
        WebSocketSession session = register("s1", 50L, null, 1L);

        handler.broadcast(50L, Map.of("type", "annotation_created"));

        verify(session, never()).sendMessage(any());
        verify(teamMemberMapper, never()).selectList(any());
    }

    @Test
    @DisplayName("发送失败后移除会话，后续广播不再尝试")
    void sendFailureRemovesSession() throws Exception {
        WebSocketSession broken = register("s1", 50L, 5L, 1L);
        when(teamMemberMapper.selectList(any())).thenReturn(List.of(member(5L, 1L)));
        doThrow(new IOException("发送失败")).when(broken).sendMessage(any());

        handler.broadcast(50L, Map.of("type", "annotation_created"));
        handler.broadcast(50L, Map.of("type", "annotation_updated"));

        verify(broken, times(1)).sendMessage(any());
    }

    /**
     * 创建 mock 会话：携带握手阶段写入的报告、团队与用户属性，并注册到处理器。
     */
    private WebSocketSession register(String id, Long reportId, Long teamId, Long userId) {
        WebSocketSession session = mock(WebSocketSession.class);
        lenient().when(session.getId()).thenReturn(id);
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(AnnotationHandshakeInterceptor.ATTR_REPORT_ID, reportId);
        attributes.put(AnnotationHandshakeInterceptor.ATTR_TEAM_ID, teamId);
        attributes.put(WebSocketAuthInterceptor.ATTR_USER_ID, userId);
        lenient().when(session.getAttributes()).thenReturn(attributes);
        handler.afterConnectionEstablished(session);
        return session;
    }

    private TeamMember member(Long teamId, Long userId) {
        return TeamMember.builder().teamId(teamId).userId(userId).status("active").build();
    }
}
