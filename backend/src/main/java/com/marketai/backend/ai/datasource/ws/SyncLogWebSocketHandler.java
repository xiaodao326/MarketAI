package com.marketai.backend.ai.datasource.ws;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.dto.SyncLogMessage;
import com.marketai.backend.ai.datasource.event.SyncLogCreatedEvent;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.entity.DataSyncLog;
import com.marketai.backend.mapper.DataSourceMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 同步日志 WebSocket 处理器。
 *
 * <p>握手认证由 {@link WebSocketAuthInterceptor} 完成。收到 {@link SyncLogCreatedEvent}
 * 后补齐数据源编码/名称, 只向 {@code isAdmin=true} 的会话推送, 避免跨租户泄露日志。
 * 发送失败只移除会话并记 debug 日志, 不影响采集流程。</p>
 */
@Slf4j
@Component
public class SyncLogWebSocketHandler extends TextWebSocketHandler {

    private final ObjectMapper objectMapper;
    private final DataSourceMapper dataSourceMapper;
    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();

    public SyncLogWebSocketHandler(ObjectMapper objectMapper, DataSourceMapper dataSourceMapper) {
        this.objectMapper = objectMapper;
        this.dataSourceMapper = dataSourceMapper;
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
     * 监听同步日志落库事件, 序列化后推送给管理员会话; 无管理员连接时不做任何事。
     */
    @EventListener
    public void onSyncLogCreated(SyncLogCreatedEvent event) {
        if (event == null || event.getLog() == null) {
            return;
        }
        String json = serialize(toMessage(event.getLog()));
        if (json == null) {
            return;
        }
        for (WebSocketSession session : sessions) {
            if (isAdmin(session)) {
                send(session, json);
            }
        }
    }

    /**
     * 组装推送消息, 并通过 data_sources 补齐编码与显示名称。
     */
    private SyncLogMessage toMessage(DataSyncLog log) {
        DataSourceInfo source = findSource(log.getSourceId());
        return SyncLogMessage.builder()
                .id(log.getId())
                .sourceId(log.getSourceId())
                .sourceCode(source == null ? null : source.getCode())
                .sourceName(source == null ? null : source.getName())
                .projectId(log.getProjectId())
                .syncType(log.getSyncType())
                .status(log.getStatus())
                .recordsCount(log.getRecordsCount())
                .errorMessage(log.getErrorMessage())
                .durationMs(log.getDurationMs())
                .startedAt(log.getStartedAt())
                .completedAt(log.getCompletedAt())
                .build();
    }

    /**
     * 查询数据源信息; sourceId 为空或查询异常时返回 null, 不影响日志推送。
     */
    private DataSourceInfo findSource(Long sourceId) {
        if (sourceId == null) {
            return null;
        }
        try {
            return dataSourceMapper.selectById(sourceId);
        } catch (Exception e) {
            log.warn("[数据源同步] 查询数据源信息失败, 日志将缺少编码/名称: sourceId={}, error={}",
                    sourceId, e.getMessage());
            return null;
        }
    }

    /**
     * 判断会话是否为管理员; 属性缺失或类型异常时按非管理员处理。
     */
    private boolean isAdmin(WebSocketSession session) {
        Map<String, Object> attributes = session.getAttributes();
        Object value = attributes == null ? null : attributes.get(WebSocketAuthInterceptor.ATTR_IS_ADMIN);
        return Boolean.TRUE.equals(value);
    }

    /**
     * 序列化消息; 失败时记 WARN 并返回 null。
     */
    private String serialize(SyncLogMessage message) {
        try {
            return objectMapper.writeValueAsString(message);
        } catch (JsonProcessingException e) {
            log.warn("[数据源同步] 同步日志消息序列化失败: {}", e.getMessage());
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
            log.debug("[数据源同步] 同步日志 WebSocket 发送失败, 移除会话: sessionId={}, error={}",
                    session.getId(), e.getMessage());
        }
    }
}
