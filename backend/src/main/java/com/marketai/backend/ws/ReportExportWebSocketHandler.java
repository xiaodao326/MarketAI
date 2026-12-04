package com.marketai.backend.ws;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.ws.WebSocketAuthInterceptor;
import com.marketai.backend.event.ReportExportProgressEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 报告导出进度 WebSocket 处理器。
 *
 * <p>握手认证由 {@link WebSocketAuthInterceptor} 完成并写入 userId。
 * 进度事件只推送给任务所有者，避免跨用户泄露报告信息；发送失败只移除会话。</p>
 */
@Slf4j
@Component
public class ReportExportWebSocketHandler extends TextWebSocketHandler {

    private final ObjectMapper objectMapper;
    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();

    public ReportExportWebSocketHandler(ObjectMapper objectMapper) {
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
     * 监听导出进度事件，只向事件所属用户推送。
     */
    @EventListener
    public void onProgress(ReportExportProgressEvent event) {
        if (event == null || event.getUserId() == null) {
            return;
        }
        String json = serialize(event);
        if (json == null) {
            return;
        }
        for (WebSocketSession session : sessions) {
            if (event.getUserId().equals(sessionUserId(session))) {
                send(session, json);
            }
        }
    }

    /**
     * 组装前端约定的消息结构，不包含内部 userId。
     */
    private Map<String, Object> toMessage(ReportExportProgressEvent event) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("taskId", event.getTaskId());
        message.put("status", event.getStatus());
        message.put("progress", event.getProgress());
        message.put("fileName", event.getFileName());
        message.put("downloadUrl", event.getDownloadUrl());
        message.put("error", event.getError());
        return message;
    }

    private String serialize(ReportExportProgressEvent event) {
        try {
            return objectMapper.writeValueAsString(toMessage(event));
        } catch (JsonProcessingException e) {
            log.warn("导出进度消息序列化失败: taskId={}, error={}", event.getTaskId(), e.getMessage());
            return null;
        }
    }

    /**
     * 读取会话属性中的用户 ID；属性缺失或类型异常时返回 null。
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
     * 向单个会话发送文本消息；失败时移除会话。
     */
    private void send(WebSocketSession session, String json) {
        try {
            synchronized (session) {
                session.sendMessage(new TextMessage(json));
            }
        } catch (Exception e) {
            sessions.remove(session);
            log.debug("导出进度 WebSocket 发送失败, 移除会话: sessionId={}, error={}",
                    session.getId(), e.getMessage());
        }
    }
}
