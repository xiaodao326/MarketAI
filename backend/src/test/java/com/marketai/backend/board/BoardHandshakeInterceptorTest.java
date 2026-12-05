package com.marketai.backend.board;

import com.marketai.backend.ai.datasource.ws.WebSocketAuthInterceptor;
import com.marketai.backend.board.ws.BoardHandshakeInterceptor;
import com.marketai.backend.entity.Project;
import com.marketai.backend.mapper.ProjectMapper;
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
 * 看板 WebSocket 握手拦截器单元测试：认证、项目、团队成员与路径解析。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("看板 WebSocket 握手拦截器")
class BoardHandshakeInterceptorTest {

    @Mock
    private ProjectMapper projectMapper;

    @Mock
    private TeamMemberMapper teamMemberMapper;

    private BoardHandshakeInterceptor interceptor;

    @BeforeEach
    void setUp() {
        interceptor = new BoardHandshakeInterceptor(projectMapper, teamMemberMapper);
    }

    @Test
    @DisplayName("缺少认证用户时拒绝握手")
    void rejectsWithoutAuthenticatedUser() {
        Map<String, Object> attributes = new HashMap<>();

        boolean accepted = handshake("/ws/board/100", attributes);

        assertThat(accepted).isFalse();
        verifyNoInteractions(projectMapper, teamMemberMapper);
    }

    @Test
    @DisplayName("项目不存在时拒绝握手")
    void rejectsUnknownProject() {
        Map<String, Object> attributes = authenticated();
        when(projectMapper.selectById(100L)).thenReturn(null);

        boolean accepted = handshake("/ws/board/100", attributes);

        assertThat(accepted).isFalse();
        verify(teamMemberMapper, never()).selectCount(any());
    }

    @Test
    @DisplayName("非 active 团队成员时拒绝握手")
    void rejectsNonMember() {
        Map<String, Object> attributes = authenticated();
        when(projectMapper.selectById(100L)).thenReturn(project(100L, 5L));
        when(teamMemberMapper.selectCount(any())).thenReturn(0L);

        boolean accepted = handshake("/ws/board/100", attributes);

        assertThat(accepted).isFalse();
    }

    @Test
    @DisplayName("团队成员通过握手并写入项目与团队属性")
    void acceptsMemberAndWritesAttributes() {
        Map<String, Object> attributes = authenticated();
        when(projectMapper.selectById(100L)).thenReturn(project(100L, 5L));
        when(teamMemberMapper.selectCount(any())).thenReturn(1L);

        boolean accepted = handshake("/ws/board/100", attributes);

        assertThat(accepted).isTrue();
        assertThat(attributes)
                .containsEntry(BoardHandshakeInterceptor.ATTR_PROJECT_ID, 100L)
                .containsEntry(BoardHandshakeInterceptor.ATTR_TEAM_ID, 5L);
    }

    @Test
    @DisplayName("非数字项目路径时拒绝握手")
    void rejectsMalformedPath() {
        Map<String, Object> attributes = authenticated();

        boolean accepted = handshake("/ws/board/abc", attributes);

        assertThat(accepted).isFalse();
        verify(projectMapper, never()).selectById(any());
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

    private Project project(Long id, Long teamId) {
        return Project.builder().id(id).teamId(teamId).name("测试项目").build();
    }
}
