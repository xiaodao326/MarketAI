package com.marketai.backend.ai.datasource.ws;

import com.marketai.backend.annotation.ws.AnnotationHandshakeInterceptor;
import com.marketai.backend.annotation.ws.AnnotationWebSocketHandler;
import com.marketai.backend.board.ws.BoardHandshakeInterceptor;
import com.marketai.backend.board.ws.BoardWebSocketHandler;
import com.marketai.backend.ws.ReportExportWebSocketHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * WebSocket 配置。
 *
 * <p>注册 {@code /ws/datasource-sync} 同步进度、{@code /ws/sync-logs} 实时同步日志、
 * {@code /ws/report-export} 导出进度、{@code /ws/board} 看板协作与
 * {@code /ws/report-annotations} 批注实时同步五个端点。
 * 所有端点握手阶段均由 {@link WebSocketAuthInterceptor} 完成 JWT 认证;
 * 看板端点再经 {@link BoardHandshakeInterceptor} 校验项目与团队成员,
 * 批注端点再经 {@link AnnotationHandshakeInterceptor} 校验报告与团队成员。</p>
 */
@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {

    private final SyncProgressWebSocketHandler syncProgressWebSocketHandler;
    private final SyncLogWebSocketHandler syncLogWebSocketHandler;
    private final ReportExportWebSocketHandler reportExportWebSocketHandler;
    private final BoardWebSocketHandler boardWebSocketHandler;
    private final AnnotationWebSocketHandler annotationWebSocketHandler;
    private final WebSocketAuthInterceptor webSocketAuthInterceptor;
    private final BoardHandshakeInterceptor boardHandshakeInterceptor;
    private final AnnotationHandshakeInterceptor annotationHandshakeInterceptor;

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
        // 认证拦截器必须在前，看板拦截器依赖其写入的 userId
        registry.addHandler(boardWebSocketHandler, "/ws/board/**")
                .addInterceptors(webSocketAuthInterceptor, boardHandshakeInterceptor)
                .setAllowedOriginPatterns("*");
        // 认证拦截器必须在前，批注拦截器依赖其写入的 userId
        registry.addHandler(annotationWebSocketHandler, "/ws/report-annotations/**")
                .addInterceptors(webSocketAuthInterceptor, annotationHandshakeInterceptor)
                .setAllowedOriginPatterns("*");
    }
}
