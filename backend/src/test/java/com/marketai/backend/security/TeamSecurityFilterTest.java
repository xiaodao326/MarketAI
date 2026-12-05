package com.marketai.backend.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.common.Constants;
import com.marketai.backend.common.Role;
import com.marketai.backend.config.TeamProperties;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.TeamMemberMapper;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("团队安全过滤器单元测试")
class TeamSecurityFilterTest {

    private static final Long USER_ID = 10L;

    private TeamMemberMapper teamMemberMapper;
    private RedisTemplate<String, Object> redisTemplate;
    private ValueOperations<String, Object> valueOperations;
    private TeamSecurityFilter filter;
    private FilterChain chain;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        teamMemberMapper = mock(TeamMemberMapper.class);
        redisTemplate = mock(RedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        filter = new TeamSecurityFilter(teamMemberMapper, redisTemplate, new ObjectMapper(), new TeamProperties());
        chain = mock(FilterChain.class);
        authenticate();
    }

    @AfterEach
    void tearDown() {
        TeamContextHolder.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Header 有效成员时设置上下文并在请求结束后清理")
    void shouldSetContextFromHeaderAndClearAfterChain() throws Exception {
        MockHttpServletRequest request = request("/api/v1/projects");
        request.addHeader("X-Team-Id", "1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(teamMemberMapper.selectOne(any())).thenReturn(member(1L, "admin"));
        assertContextInsideChain(request, response, 1L, Role.ADMIN);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        assertThat(TeamContextHolder.get()).isNull();
    }

    @Test
    @DisplayName("Header 缺失时回退 Redis 激活团队")
    void shouldFallbackToRedisActiveTeam() throws Exception {
        MockHttpServletRequest request = request("/api/v1/projects");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(valueOperations.get(Constants.ACTIVE_TEAM_PREFIX + USER_ID)).thenReturn(2L);
        when(teamMemberMapper.selectOne(any())).thenReturn(member(2L, "editor"));
        assertContextInsideChain(request, response, 2L, Role.EDITOR);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        assertThat(TeamContextHolder.get()).isNull();
    }

    @Test
    @DisplayName("Header 与 Redis 均缺失时回退首个 active 团队")
    void shouldFallbackToFirstActiveTeam() throws Exception {
        MockHttpServletRequest request = request("/api/v1/projects");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(valueOperations.get(Constants.ACTIVE_TEAM_PREFIX + USER_ID)).thenReturn(null);
        when(teamMemberMapper.selectList(any())).thenReturn(List.of(member(3L, "viewer")));
        assertContextInsideChain(request, response, 3L, Role.VIEWER);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    @Test
    @DisplayName("Header 指向非成员团队时返回 HTTP 200 code 8002 且不执行后续链路")
    void shouldRejectHeaderTeamWithoutMembership() throws Exception {
        MockHttpServletRequest request = request("/api/v1/projects");
        request.addHeader("X-Team-Id", "99");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(teamMemberMapper.selectOne(any())).thenReturn(null);

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(any(), any());
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).contains("\"code\":8002");
        assertThat(TeamContextHolder.get()).isNull();
    }

    @Test
    @DisplayName("团队路径成员校验失败返回 HTTP 200 code 8002 而不是 500")
    void shouldRejectTeamPathWithoutMembership() throws Exception {
        MockHttpServletRequest request = request("/api/v2/teams/5");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(teamMemberMapper.selectOne(any())).thenReturn(null);

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(any(), any());
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).contains("\"code\":8002");
        assertThat(TeamContextHolder.get()).isNull();
    }

    @Test
    @DisplayName("团队角色数据非法时返回 8002 而不是 500")
    void shouldRejectInvalidRoleInTeamPath() throws Exception {
        MockHttpServletRequest request = request("/api/v2/teams/5");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(teamMemberMapper.selectOne(any())).thenReturn(member(5L, "ghost"));

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(any(), any());
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).contains("\"code\":8002");
    }

    @Test
    @DisplayName("Redis 激活团队不是成员时回退首个 active 团队")
    void shouldFallbackWhenRedisTeamIsNotMember() throws Exception {
        MockHttpServletRequest request = request("/api/v1/projects");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(valueOperations.get(Constants.ACTIVE_TEAM_PREFIX + USER_ID)).thenReturn(9L);
        when(teamMemberMapper.selectOne(any())).thenReturn(null);
        when(teamMemberMapper.selectList(any())).thenReturn(List.of(member(3L, "viewer")));
        assertContextInsideChain(request, response, 3L, Role.VIEWER);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    @Test
    @DisplayName("Header 格式非法时返回 8002")
    void shouldRejectInvalidHeader() throws Exception {
        MockHttpServletRequest request = request("/api/v1/projects");
        request.addHeader("X-Team-Id", "abc");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(any(), any());
        assertThat(response.getContentAsString()).contains("\"code\":8002");
    }

    @Test
    @DisplayName("用户没有任何团队时返回 HTTP 200 code 8010")
    void shouldRejectWhenNoTeamAvailable() throws Exception {
        MockHttpServletRequest request = request("/api/v1/projects");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(valueOperations.get(Constants.ACTIVE_TEAM_PREFIX + USER_ID)).thenReturn(null);
        when(teamMemberMapper.selectList(any())).thenReturn(Collections.emptyList());

        filter.doFilter(request, response, chain);

        verify(chain, never()).doFilter(any(), any());
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).contains("\"code\":8010");
    }

    @Test
    @DisplayName("公开与非团队路径直接跳过过滤器")
    void shouldSkipPublicAndNonTeamPaths() throws Exception {
        List<String> paths = List.of(
                "/api/v2/share/token",
                "/api/v2/invitations/token",
                "/api/v1/auth/login",
                "/api/v2/datasources",
                "/api/v2/datasources/stats",
                "/api/v1/datasource/status",
                "/api/v1/llm/chat",
                "/swagger-ui/index.html",
                "/v3/api-docs",
                "/actuator/health",
                "/ws/sync-logs"
        );
        for (String path : paths) {
            MockHttpServletRequest request = request(path);
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter.doFilter(request, response, chain);
        }

        verify(chain, org.mockito.Mockito.times(paths.size())).doFilter(any(), any());
        verifyNoInteractions(teamMemberMapper, redisTemplate);
        assertThat(TeamContextHolder.get()).isNull();
    }

    @Test
    @DisplayName("团队路径无 Header 时按路径 teamId 校验成员并设置上下文")
    void shouldResolveTeamFromPath() throws Exception {
        MockHttpServletRequest request = request("/api/v2/teams/2/members");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(teamMemberMapper.selectOne(any())).thenReturn(member(2L, "editor"));
        assertContextInsideChain(request, response, 2L, Role.EDITOR);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(valueOperations, never()).get(any());
    }

    @Test
    @DisplayName("团队列表路径不按团队路径处理")
    void shouldNotTreatTeamListAsTeamPath() throws Exception {
        MockHttpServletRequest request = request("/api/v2/teams");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verifyNoInteractions(teamMemberMapper, redisTemplate);
    }

    @Test
    @DisplayName("跳过路径按路径边界匹配")
    void shouldMatchSkipPrefixesOnBoundary() {
        assertThat(filter.shouldNotFilter(request("/api/v2/share/token"))).isTrue();
        assertThat(filter.shouldNotFilter(request("/api/v2/shareXYZ"))).isFalse();
        assertThat(filter.shouldNotFilter(request("/api/v2/datasourcesXYZ"))).isFalse();
        assertThat(filter.shouldNotFilter(request("/api/v2/datasources/custom/parse"))).isFalse();
    }

    @Test
    @DisplayName("带 projectId 的数据源同步与日志需要团队上下文")
    void shouldRequireTeamForProjectScopedDatasourceRequests() {
        MockHttpServletRequest sync = request("/api/v2/datasources/weibo/sync");
        sync.setParameter("projectId", "100");
        MockHttpServletRequest logs = request("/api/v2/datasources/sync-logs");
        logs.setParameter("projectId", "100");
        MockHttpServletRequest syncWithoutProject = request("/api/v2/datasources/weibo/sync");

        assertThat(filter.shouldNotFilter(sync)).isFalse();
        assertThat(filter.shouldNotFilter(logs)).isFalse();
        // 无 projectId 的全量同步仍按全局管理员能力处理
        assertThat(filter.shouldNotFilter(syncWithoutProject)).isTrue();
    }

    @Test
    @DisplayName("自定义数据源路径需要团队上下文")
    void shouldRequireTeamForCustomDatasourcePath() throws Exception {
        MockHttpServletRequest request = request("/api/v2/datasources/custom/parse");
        request.addHeader("X-Team-Id", "1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(teamMemberMapper.selectOne(any())).thenReturn(member(1L, "editor"));
        assertContextInsideChain(request, response, 1L, Role.EDITOR);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    @Test
    @DisplayName("未认证请求直接放行，由 Spring Security 处理")
    void shouldPassThroughWhenUnauthenticated() throws Exception {
        SecurityContextHolder.clearContext();
        MockHttpServletRequest request = request("/api/v1/projects");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verifyNoInteractions(teamMemberMapper, redisTemplate);
    }

    @Test
    @DisplayName("看板任务路径需要团队上下文")
    void shouldRequireTeamForBoardTasks() throws Exception {
        MockHttpServletRequest request = request("/api/v2/board/tasks");
        request.addHeader("X-Team-Id", "1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(teamMemberMapper.selectOne(any())).thenReturn(member(1L, "admin"));
        assertContextInsideChain(request, response, 1L, Role.ADMIN);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    @Test
    @DisplayName("批注详情路径需要团队上下文")
    void shouldRequireTeamForAnnotationActions() throws Exception {
        MockHttpServletRequest request = request("/api/v2/annotations/12");
        request.addHeader("X-Team-Id", "1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(teamMemberMapper.selectOne(any())).thenReturn(member(1L, "editor"));
        assertContextInsideChain(request, response, 1L, Role.EDITOR);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    @Test
    @DisplayName("活动流路径需要团队上下文")
    void shouldRequireTeamForActivities() throws Exception {
        MockHttpServletRequest request = request("/api/v2/activities");
        request.setParameter("teamId", "1");
        request.addHeader("X-Team-Id", "1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(teamMemberMapper.selectOne(any())).thenReturn(member(1L, "viewer"));
        assertContextInsideChain(request, response, 1L, Role.VIEWER);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    private void assertContextInsideChain(MockHttpServletRequest request,
                                          MockHttpServletResponse response,
                                          Long teamId,
                                          Role role) throws Exception {
        doAnswer(invocation -> {
            TeamContextHolder.TeamContext context = TeamContextHolder.get();
            assertThat(context).isNotNull();
            assertThat(context.userId()).isEqualTo(USER_ID);
            assertThat(context.teamId()).isEqualTo(teamId);
            assertThat(context.role()).isEqualTo(role);
            return null;
        }).when(chain).doFilter(request, response);
    }

    private MockHttpServletRequest request(String path) {
        return new MockHttpServletRequest("GET", path);
    }

    private void authenticate() {
        User user = new User();
        user.setId(USER_ID);
        user.setStatus(1);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, Collections.emptyList()));
    }

    private TeamMember member(Long teamId, String role) {
        return TeamMember.builder()
                .teamId(teamId)
                .userId(USER_ID)
                .role(role)
                .status("active")
                .build();
    }
}
