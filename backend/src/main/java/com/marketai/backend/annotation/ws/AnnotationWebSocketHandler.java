package com.marketai.backend.annotation.ws;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.ws.WebSocketAuthInterceptor;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.mapper.TeamMemberMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 批注 WebSocket 处理器。
 *
 * <p>握手阶段由 {@link AnnotationHandshakeInterceptor} 完成报告与团队成员校验, 会话按 reportId
 * 分组。每次广播前都重新查询报告所属团队的 active 成员, 只推送给仍在团队中的会话,
 * 成员被移除后即使连接未断也收不到消息。查询成员异常时 fail closed, 不向任何人发送,
 * 绝不退化为全量广播。</p>
 */
@Slf4j
@Component
public class AnnotationWebSocketHandler extends TextWebSocketHandler {

    private static final String ACTIVE_STATUS = "active";

    private final ObjectMapper objectMapper;
    private final TeamMemberMapper teamMemberMapper;
    private final Map<Long, Set<WebSocketSession>> sessionsByReport = new ConcurrentHashMap<>();

    public AnnotationWebSocketHandler(ObjectMapper objectMapper, TeamMemberMapper teamMemberMapper) {
        this.objectMapper = objectMapper;
        this.teamMemberMapper = teamMemberMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        Long reportId = reportId(session);
        if (reportId == null) {
            // 缺少握手属性说明会话不受信任, 直接关闭而不是注册
            log.warn("[批注] WebSocket 会话缺少报告属性, 关闭连接: sessionId={}", session.getId());
            closeSession(session);
            return;
        }
        sessionsByReport
                .computeIfAbsent(reportId, key -> ConcurrentHashMap.newKeySet())
                .add(session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Long reportId = reportId(session);
        if (reportId != null) {
            removeSession(reportId, session);
            return;
        }
        // 属性缺失时兜底遍历，避免关闭后残留会话继续接收消息
        sessionsByReport.values().forEach(sessions -> sessions.remove(session));
    }

    /**
     * 向报告会话广播消息; 只发送给报告所属团队的 active 成员。
     */
    public void broadcast(Long reportId, Map<String, Object> message) {
        sendToReport(reportId, message, null);
    }

    /**
     * 向报告中指定的被提及用户广播消息; 目标用户为空时不做任何事。
     */
    public void broadcastMention(Long reportId, List<Long> userIds, Map<String, Object> message) {
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        sendToReport(reportId, message, new HashSet<>(userIds));
    }

    /**
     * 广播主流程: 先按会话属性解析团队并查询 active 成员, 再逐个过滤目标会话。
     *
     * @param targetUserIds 为 null 表示报告内全部 active 成员, 否则仅限这些用户
     */
    private void sendToReport(Long reportId, Map<String, Object> message, Set<Long> targetUserIds) {
        if (reportId == null || message == null) {
            return;
        }
        Set<WebSocketSession> sessions = sessionsByReport.get(reportId);
        if (sessions == null || sessions.isEmpty()) {
            return;
        }
        String json = serialize(message);
        if (json == null) {
            return;
        }
        Long teamId = resolveTeamId(sessions);
        if (teamId == null) {
            // 无法确定团队归属时 fail closed, 绝不退化为全量广播
            log.warn("[批注] 无法解析报告团队, 跳过本次广播: reportId={}", reportId);
            return;
        }
        Set<Long> memberUserIds = listActiveMemberUserIds(teamId);
        if (memberUserIds.isEmpty()) {
            log.debug("[批注] 团队无 active 成员, 跳过本次广播: teamId={}", teamId);
            return;
        }
        for (WebSocketSession session : sessions) {
            Long sessionUserId = sessionUserId(session);
            if (sessionUserId == null || !memberUserIds.contains(sessionUserId)) {
                continue;
            }
            if (targetUserIds != null && !targetUserIds.contains(sessionUserId)) {
                continue;
            }
            send(reportId, session, json);
        }
    }

    /**
     * 从会话属性解析团队 ID; 取第一个非空值, 属性缺失返回 null。
     */
    private Long resolveTeamId(Set<WebSocketSession> sessions) {
        for (WebSocketSession session : sessions) {
            Map<String, Object> attributes = session.getAttributes();
            Object value = attributes == null ? null : attributes.get(AnnotationHandshakeInterceptor.ATTR_TEAM_ID);
            if (value instanceof Number number) {
                return number.longValue();
            }
        }
        return null;
    }

    /**
     * 查询团队 active 成员的 userId 集合; 查询异常时返回空集合, fail closed。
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
            log.warn("[批注] 查询团队成员失败, 跳过本次推送: teamId={}, error={}",
                    teamId, e.getMessage());
            return Set.of();
        }
    }

    /**
     * 读取会话属性中的报告 ID; 属性缺失或类型异常时返回 null。
     */
    private Long reportId(WebSocketSession session) {
        Map<String, Object> attributes = session.getAttributes();
        Object value = attributes == null ? null : attributes.get(AnnotationHandshakeInterceptor.ATTR_REPORT_ID);
        if (value instanceof Number number) {
            return number.longValue();
        }
        return null;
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
    private String serialize(Map<String, Object> message) {
        try {
            return objectMapper.writeValueAsString(message);
        } catch (JsonProcessingException e) {
            log.warn("[批注] WebSocket 消息序列化失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 向单个会话发送文本消息; 失败时移除会话, 不影响其他接收者。
     */
    private void send(Long reportId, WebSocketSession session, String json) {
        try {
            synchronized (session) {
                session.sendMessage(new TextMessage(json));
            }
        } catch (Exception e) {
            removeSession(reportId, session);
            log.debug("[批注] WebSocket 发送失败, 移除会话: sessionId={}, error={}",
                    session.getId(), e.getMessage());
        }
    }

    /**
     * 从报告分组移除会话, 分组为空时清理分组。
     */
    private void removeSession(Long reportId, WebSocketSession session) {
        Set<WebSocketSession> sessions = sessionsByReport.get(reportId);
        if (sessions == null) {
            return;
        }
        sessions.remove(session);
        if (sessions.isEmpty()) {
            sessionsByReport.remove(reportId, sessions);
        }
    }

    /**
     * 关闭不受信任的会话; 关闭异常只记 debug 日志。
     */
    private void closeSession(WebSocketSession session) {
        try {
            session.close(CloseStatus.POLICY_VIOLATION);
        } catch (Exception e) {
            log.debug("[批注] 关闭 WebSocket 会话失败: sessionId={}, error={}",
                    session.getId(), e.getMessage());
        }
    }
}
