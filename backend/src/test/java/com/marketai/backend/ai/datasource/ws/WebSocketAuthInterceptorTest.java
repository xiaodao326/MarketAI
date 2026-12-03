package com.marketai.backend.ai.datasource.ws;

import com.marketai.backend.common.AdminChecker;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.security.JwtUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.socket.WebSocketHandler;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("WebSocket 握手认证拦截器单元测试")
@ExtendWith(MockitoExtension.class)
class WebSocketAuthInterceptorTest {

    @Mock
    private JwtUtils jwtUtils;

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private ValueOperations<String, Object> valueOperations;

    @Mock
    private UserMapper userMapper;

    @Mock
    private AdminChecker adminChecker;

    private WebSocketAuthInterceptor interceptor;

    @BeforeEach
    void setUp() {
        interceptor = new WebSocketAuthInterceptor(jwtUtils, redisTemplate, userMapper, adminChecker);
    }

    @Test
    @DisplayName("合法管理员 token 握手成功并写入 userId 与 isAdmin=true")
    void shouldAcceptValidAdminToken() {
        User user = userWithStatus(1);
        user.setEmail("admin@x.com");
        when(jwtUtils.validateToken("abc")).thenReturn(true);
        when(jwtUtils.getUserIdFromToken("abc")).thenReturn(1L);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("marketai:token:1")).thenReturn("abc");
        when(userMapper.selectById(1L)).thenReturn(user);
        when(adminChecker.isAdmin(user)).thenReturn(true);

        Map<String, Object> attributes = new HashMap<>();
        boolean accepted = interceptor.beforeHandshake(
                requestWithToken("abc"), newResponse(), mock(WebSocketHandler.class), attributes);

        assertThat(accepted).isTrue();
        assertThat(attributes).containsEntry("userId", 1L);
        assertThat(attributes).containsEntry(WebSocketAuthInterceptor.ATTR_IS_ADMIN, true);
    }

    @Test
    @DisplayName("合法普通用户握手成功且 isAdmin=false")
    void shouldAcceptValidNormalUser() {
        User user = userWithStatus(1);
        user.setEmail("user@x.com");
        when(jwtUtils.validateToken("abc")).thenReturn(true);
        when(jwtUtils.getUserIdFromToken("abc")).thenReturn(1L);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("marketai:token:1")).thenReturn("abc");
        when(userMapper.selectById(1L)).thenReturn(user);
        when(adminChecker.isAdmin(user)).thenReturn(false);

        Map<String, Object> attributes = new HashMap<>();
        boolean accepted = interceptor.beforeHandshake(
                requestWithToken("abc"), newResponse(), mock(WebSocketHandler.class), attributes);

        assertThat(accepted).isTrue();
        assertThat(attributes).containsEntry("userId", 1L);
        assertThat(attributes).containsEntry(WebSocketAuthInterceptor.ATTR_IS_ADMIN, false);
    }

    @Test
    @DisplayName("缺少 token 时拒绝握手")
    void shouldRejectMissingToken() {
        Map<String, Object> attributes = new HashMap<>();
        boolean accepted = interceptor.beforeHandshake(
                plainRequest(), newResponse(), mock(WebSocketHandler.class), attributes);

        assertThat(accepted).isFalse();
        assertThat(attributes).doesNotContainKey("userId");
        verify(jwtUtils, never()).validateToken(org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    @DisplayName("Redis 中 token 不一致时拒绝握手")
    void shouldRejectTokenMismatch() {
        when(jwtUtils.validateToken("abc")).thenReturn(true);
        when(jwtUtils.getUserIdFromToken("abc")).thenReturn(1L);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("marketai:token:1")).thenReturn("other");

        Map<String, Object> attributes = new HashMap<>();
        boolean accepted = interceptor.beforeHandshake(
                requestWithToken("abc"), newResponse(), mock(WebSocketHandler.class), attributes);

        assertThat(accepted).isFalse();
        assertThat(attributes).doesNotContainKey("userId");
        verify(userMapper, never()).selectById(org.mockito.ArgumentMatchers.anyLong());
    }

    /** 构造带 token 查询参数的握手请求 */
    private ServerHttpRequest requestWithToken(String token) {
        MockHttpServletRequest servletRequest = new MockHttpServletRequest("GET", "/ws/datasource-sync");
        servletRequest.setQueryString("token=" + token);
        servletRequest.setParameter("token", token);
        return new ServletServerHttpRequest(servletRequest);
    }

    /** 构造不带任何参数的握手请求 */
    private ServerHttpRequest plainRequest() {
        return new ServletServerHttpRequest(
                new MockHttpServletRequest("GET", "/ws/datasource-sync"));
    }

    private ServerHttpResponse newResponse() {
        return new ServletServerHttpResponse(new MockHttpServletResponse());
    }

    private User userWithStatus(int status) {
        User user = new User();
        user.setId(1L);
        user.setStatus(status);
        return user;
    }
}
