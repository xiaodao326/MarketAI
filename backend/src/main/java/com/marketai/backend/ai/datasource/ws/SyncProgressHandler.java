package com.marketai.backend.ai.datasource.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 同步进度 WebSocket 推送
 * 客户端连接 /ws/datasources/sync 后, broadcast() 将事件序列化推送给所有活跃会话
 * 设计为单 topic 广播 (所有订阅者均收到全量事件), Phase 1 简化场景
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SyncProgressHandler extends TextWebSocketHandler {

    private final ObjectMapper objectMapper;
    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        sessions.add(session);
        log.info("[WS] 客户端连接: id={}, 当前订阅 {}", session.getId(), sessions.size());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session);
        log.info("[WS] 客户端断开: id={}, 剩余 {}", session.getId(), sessions.size());
    }

    public void broadcast(SyncProgressEvent event) {
        if (sessions.isEmpty()) return;
        String payload;
        try {
            payload = objectMapper.writeValueAsString(event);
        } catch (Exception e) {
            log.warn("[WS] 事件序列化失败: {}", e.getMessage());
            return;
        }
        TextMessage msg = new TextMessage(payload);
        for (WebSocketSession s : sessions) {
            if (!s.isOpen()) {
                sessions.remove(s);
                continue;
            }
            try {
                s.sendMessage(msg);
            } catch (Exception e) {
                log.warn("[WS] 推送失败, 移除会话: id={}, err={}", s.getId(), e.getMessage());
                sessions.remove(s);
            }
        }
    }
}
