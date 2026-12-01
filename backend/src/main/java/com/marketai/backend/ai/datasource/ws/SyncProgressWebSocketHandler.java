package com.marketai.backend.ai.datasource.ws;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.dto.SyncProgressMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 数据源同步进度 WebSocket 处理器。
 *
 * <p>本任务只维护连接集合与广播; 握手认证与端点注册在后续任务补充。
 * 发送失败时移除会话并记 debug 日志, 不影响采集流程。</p>
 */
@Slf4j
@Component
public class SyncProgressWebSocketHandler extends TextWebSocketHandler {

    private final ObjectMapper objectMapper;
    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();

    public SyncProgressWebSocketHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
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
     * 向所有已连接客户端广播进度消息; 无连接时不做任何事。
     */
    public void broadcast(SyncProgressMessage message) {
        String json;
        try {
            json = objectMapper.writeValueAsString(message);
        } catch (JsonProcessingException e) {
            log.warn("[数据源同步] 进度消息序列化失败: {}", e.getMessage());
            return;
        }

        for (WebSocketSession session : sessions) {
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
}
