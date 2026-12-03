package com.marketai.backend.ai.datasource.ws;

import com.marketai.backend.common.AdminChecker;
import com.marketai.backend.common.Constants;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.security.JwtUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;

/**
 * 数据源同步进度 WebSocket 握手认证拦截器。
 *
 * <p>从查询参数 {@code token} 取 JWT, 校验签名、Redis 中 token 一致性以及用户状态;
 * 任意一步失败都拒绝握手。认证通过后把 userId 写入会话属性, 供处理器识别连接归属。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WebSocketAuthInterceptor implements HandshakeInterceptor {

    /** 握手成功后写入会话属性的用户 ID key */
    public static final String ATTR_USER_ID = "userId";

    /** 握手成功后写入会话属性的管理员标识 key */
    public static final String ATTR_IS_ADMIN = "isAdmin";

    private final JwtUtils jwtUtils;
    private final RedisTemplate<String, Object> redisTemplate;
    private final UserMapper userMapper;
    private final AdminChecker adminChecker;

    @Override
    public boolean beforeHandshake(ServerHttpRequest request,
                                   ServerHttpResponse response,
                                   WebSocketHandler wsHandler,
                                   Map<String, Object> attributes) {
        String token = extractToken(request);
        if (!StringUtils.hasText(token)) {
            log.debug("[数据源同步] WebSocket 握手缺少 token, 拒绝连接");
            return false;
        }

        try {
            // 校验 JWT 签名与有效期
            if (!jwtUtils.validateToken(token)) {
                return false;
            }
            Long userId = jwtUtils.getUserIdFromToken(token);
            if (userId == null) {
                return false;
            }
            // Redis 中的 token 必须与握手 token 一致, 支持主动失效
            String cachedToken = (String) redisTemplate.opsForValue()
                    .get(Constants.REDIS_TOKEN_PREFIX + userId);
            if (!token.equals(cachedToken)) {
                return false;
            }
            // 用户必须存在且未被禁用
            User user = userMapper.selectById(userId);
            if (user == null || user.getStatus() == 0) {
                return false;
            }
            attributes.put(ATTR_USER_ID, userId);
            attributes.put(ATTR_IS_ADMIN, adminChecker.isAdmin(user));
            return true;
        } catch (Exception e) {
            // 认证异常一律拒绝握手, 不记录 token 原文
            log.debug("[数据源同步] WebSocket 握手认证失败: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public void afterHandshake(ServerHttpRequest request,
                               ServerHttpResponse response,
                               WebSocketHandler wsHandler,
                               Exception exception) {
        // 握手完成后无需额外处理
    }

    /**
     * 从 URI 查询串中取 token; Servlet 环境下回退到请求参数解析。
     */
    private String extractToken(ServerHttpRequest request) {
        String token = UriComponentsBuilder.fromUri(request.getURI())
                .build()
                .getQueryParams()
                .getFirst("token");
        if (!StringUtils.hasText(token) && request instanceof ServletServerHttpRequest servletRequest) {
            token = servletRequest.getServletRequest().getParameter("token");
        }
        return token;
    }
}
