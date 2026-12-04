package com.marketai.backend.ai.datasource.ws;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.dto.SyncProgressMessage;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.mapper.TeamMemberMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 数据源同步进度 WebSocket 处理器。
 *
 * <p>握手认证由 {@link WebSocketAuthInterceptor} 完成, 并把 userId 写入会话属性。
 * 项目级进度推送给项目所属团队的 active 成员 ({@link #broadcastToTeam}), 源级聚合事件
 * (不含 keyword/projectId/teamId) 才允许广播给所有连接。发送失败时移除会话并记 debug
 * 日志, 不影响采集流程。</p>
 */
@Slf4j
@Component
public class SyncProgressWebSocketHandler extends TextWebSocketHandler {

    private static final String ACTIVE_STATUS = "active";

    private final ObjectMapper objectMapper;
    private final TeamMemberMapper teamMemberMapper;
    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();

    public SyncProgressWebSocketHandler(ObjectMapper objectMapper, TeamMemberMapper teamMemberMapper) {
        this.objectMapper = objectMapper;
        this.teamMemberMapper = teamMemberMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        sessions.add(session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session);
    }

    /**
     * 向所有已连接客户端广播聚合进度消息; 无连接时不做任何事。
     *
     * <p>仅允许不含 keyword/projectId 的源级事件, 防止把租户数据推给其他用户。</p>
     */
    public void broadcast(SyncProgressMessage message) {
        if (message == null) {
            return;
        }
        if (message.getProjectId() != null || message.getKeyword() != null
                || message.getTeamId() != null) {
            log.warn("[数据源同步] 聚合广播消息包含项目、团队或关键词字段, 已丢弃: type={}, sourceCode={}",
                    message.getType(), message.getSourceCode());
            return;
        }
        String json = serialize(message);
        if (json == null) {
            return;
        }
        for (WebSocketSession session : sessions) {
            send(session, json);
        }
    }

    /**
     * 只向指定用户已建立的连接推送消息; userId 为空或无匹配连接时不做任何事。
     */
    public void broadcastToUser(Long userId, SyncProgressMessage message) {
        if (userId == null || message == null) {
            return;
        }
        String json = serialize(message);
        if (json == null) {
            return;
        }
        for (WebSocketSession session : sessions) {
            Long sessionUserId = sessionUserId(session);
            if (userId.equals(sessionUserId)) {
                send(session, json);
            }
        }
    }

    /**
     * 只向指定团队的 active 成员推送项目级消息; 团队成员查询或发送失败不影响采集。
     */
    public void broadcastToTeam(Long teamId, SyncProgressMessage message) {
        if (teamId == null || message == null) {
            return;
        }
        String json = serialize(message);
        if (json == null) {
            return;
        }
        Set<Long> memberUserIds = listActiveMemberUserIds(teamId);
        if (memberUserIds.isEmpty()) {
            return;
        }
        for (WebSocketSession session : sessions) {
            if (memberUserIds.contains(sessionUserId(session))) {
                send(session, json);
            }
        }
    }

    /**
     * 查询团队 active 成员的 userId 集合; 查询异常时返回空集合, 避免影响采集流程。
     */
    private Set<Long> listActiveMemberUserIds(Long teamId) {
        try {
            List<TeamMember> members = teamMemberMapper.selectList(new LambdaQueryWrapper<TeamMember>()
                    .eq(TeamMember::getTeamId, teamId)
                    .eq(TeamMember::getStatus, ACTIVE_STATUS));
            if (members == null) {
                return Set.of();
            }
            return members.stream()
                    .map(TeamMember::getUserId)
                    .filter(userId -> userId != null)
                    .collect(Collectors.toSet());
        } catch (Exception e) {
            log.warn("[数据源同步] 查询团队成员失败, 跳过本次推送: teamId={}, error={}",
                    teamId, e.getMessage());
            return Set.of();
        }
    }

    /**
     * 读取会话属性中的用户 ID; 属性缺失或类型异常时返回 null。
     */
    private Long sessionUserId(WebSocketSession session) {
        Map<String, Object> attributes = session.getAttributes();
        Object value = attributes == null ? null : attributes.get(WebSocketAuthInterceptor.ATTR_USER_ID);
        if (value instanceof Number number) {
            return number.longValue();
        }
        return null;
    }

    /**
     * 序列化消息; 失败时记 WARN 并返回 null。
     */
    private String serialize(SyncProgressMessage message) {
        try {
            return objectMapper.writeValueAsString(message);
        } catch (JsonProcessingException e) {
            log.warn("[数据源同步] 进度消息序列化失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 向单个会话发送文本消息; 失败时移除会话。
     */
    private void send(WebSocketSession session, String json) {
        try {
            synchronized (session) {
                session.sendMessage(new TextMessage(json));
            }
        } catch (Exception e) {
            sessions.remove(session);
            log.debug("[数据源同步] WebSocket 发送失败, 移除会话: sessionId={}, error={}",
                    session.getId(), e.getMessage());
        }
    }
}
