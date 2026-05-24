package com.marketai.backend.config;

import com.marketai.backend.ai.datasource.ws.SyncProgressHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * WebSocket 端点注册:
 *   - /ws/datasources/sync : 数据源同步进度推送 (无鉴权, Phase 1 简化, Phase 2 引入 token 校验)
 */
@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {

    private final SyncProgressHandler syncProgressHandler;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(syncProgressHandler, "/ws/datasources/sync")
                .setAllowedOriginPatterns("*");
    }
}
