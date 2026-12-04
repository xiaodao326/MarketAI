package com.marketai.backend.ai.datasource.ws;

import com.marketai.backend.ws.ReportExportWebSocketHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * WebSocket 配置。
 *
 * <p>注册 {@code /ws/datasource-sync} 同步进度、{@code /ws/sync-logs} 实时同步日志
 * 与 {@code /ws/report-export} 导出进度三个端点,
 * 握手阶段均由 {@link WebSocketAuthInterceptor} 完成 JWT 认证。</p>
 */
@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {

    private final SyncProgressWebSocketHandler syncProgressWebSocketHandler;
    private final SyncLogWebSocketHandler syncLogWebSocketHandler;
    private final ReportExportWebSocketHandler reportExportWebSocketHandler;
    private final WebSocketAuthInterceptor webSocketAuthInterceptor;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(syncProgressWebSocketHandler, "/ws/datasource-sync")
                .addInterceptors(webSocketAuthInterceptor)
                .setAllowedOriginPatterns("*");
        registry.addHandler(syncLogWebSocketHandler, "/ws/sync-logs")
                .addInterceptors(webSocketAuthInterceptor)
                .setAllowedOriginPatterns("*");
        registry.addHandler(reportExportWebSocketHandler, "/ws/report-export")
                .addInterceptors(webSocketAuthInterceptor)
                .setAllowedOriginPatterns("*");
    }
}
