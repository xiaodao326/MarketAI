package com.marketai.backend.annotation;

import com.marketai.backend.ai.datasource.ws.WebSocketAuthInterceptor;
import com.marketai.backend.annotation.ws.AnnotationHandshakeInterceptor;
import com.marketai.backend.entity.Report;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.TeamMemberMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;

import java.net.URI;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 批注 WebSocket 握手拦截器单元测试：认证、报告、团队成员与路径解析。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("批注 WebSocket 握手拦截器")
class AnnotationHandshakeInterceptorTest {

    @Mock
    private ReportMapper reportMapper;

    @Mock
    private TeamMemberMapper teamMemberMapper;

    private AnnotationHandshakeInterceptor interceptor;

    @BeforeEach
    void setUp() {
        interceptor = new AnnotationHandshakeInterceptor(reportMapper, teamMemberMapper);
    }

    @Test
    @DisplayName("缺少认证用户时拒绝握手")
    void rejectsWithoutUser() {
        Map<String, Object> attributes = new HashMap<>();

        boolean accepted = handshake("/ws/report-annotations/50", attributes);

        assertThat(accepted).isFalse();
        verifyNoInteractions(reportMapper, teamMemberMapper);
    }

    @Test
    @DisplayName("报告不存在时拒绝握手")
    void rejectsUnknownReport() {
        Map<String, Object> attributes = authenticated();
        when(reportMapper.selectById(50L)).thenReturn(null);

        boolean accepted = handshake("/ws/report-annotations/50", attributes);

        assertThat(accepted).isFalse();
        verify(teamMemberMapper, never()).selectCount(any());
    }

    @Test
    @DisplayName("非 active 团队成员时拒绝握手")
    void rejectsNonMember() {
        Map<String, Object> attributes = authenticated();
        when(reportMapper.selectById(50L)).thenReturn(report(50L, 5L));
        when(teamMemberMapper.selectCount(any())).thenReturn(0L);

        boolean accepted = handshake("/ws/report-annotations/50", attributes);

        assertThat(accepted).isFalse();
    }

    @Test
    @DisplayName("团队成员通过握手并写入报告与团队属性")
    void acceptsMemberAndWritesAttributes() {
        Map<String, Object> attributes = authenticated();
        when(reportMapper.selectById(50L)).thenReturn(report(50L, 5L));
        when(teamMemberMapper.selectCount(any())).thenReturn(1L);

        boolean accepted = handshake("/ws/report-annotations/50", attributes);

        assertThat(accepted).isTrue();
        assertThat(attributes)
                .containsEntry(AnnotationHandshakeInterceptor.ATTR_REPORT_ID, 50L)
                .containsEntry(AnnotationHandshakeInterceptor.ATTR_TEAM_ID, 5L);
    }

    @Test
    @DisplayName("非数字或溢出报告路径时拒绝握手")
    void rejectsMalformedPath() {
        Map<String, Object> attributes = authenticated();

        boolean malformed = handshake("/ws/report-annotations/abc", attributes);
        boolean overflow = handshake("/ws/report-annotations/99999999999999999999", attributes);

        assertThat(malformed).isFalse();
        assertThat(overflow).isFalse();
        verify(reportMapper, never()).selectById(any());
    }

    private boolean handshake(String path, Map<String, Object> attributes) {
        ServerHttpRequest request = mock(ServerHttpRequest.class);
        // 缺少 userId 的分支在解析路径前就返回，这里用 lenient 允许该 stub 未被使用
        lenient().when(request.getURI()).thenReturn(URI.create("ws://localhost" + path + "?token=jwt"));
        ServerHttpResponse response = mock(ServerHttpResponse.class);
        WebSocketHandler handler = mock(WebSocketHandler.class);
        return interceptor.beforeHandshake(request, response, handler, attributes);
    }

    private Map<String, Object> authenticated() {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(WebSocketAuthInterceptor.ATTR_USER_ID, 1L);
        return attributes;
    }

    private Report report(Long id, Long teamId) {
        return Report.builder().id(id).teamId(teamId).title("测试报告").build();
    }
}
