package com.marketai.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Constants;
import com.marketai.backend.common.Role;
import com.marketai.backend.dto.team.CreateTeamRequest;
import com.marketai.backend.dto.team.UpdateMemberRoleRequest;
import com.marketai.backend.entity.Team;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.ProjectMapper;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.TeamMapper;
import com.marketai.backend.mapper.TeamMemberMapper;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.security.TeamAccessService;
import com.marketai.backend.security.TeamContextHolder;
import com.marketai.backend.service.impl.TeamServiceImpl;
import com.marketai.backend.vo.team.TeamVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("团队服务单元测试")
@ExtendWith(MockitoExtension.class)
class TeamServiceTest {

    private static final Long USER_ID = 10L;
    private static final Long TEAM_ID = 1L;
    private static final Long OTHER_USER_ID = 20L;
    private static final Long OWNER_ID = 30L;

    @Mock
    private TeamMapper teamMapper;

    @Mock
    private TeamMemberMapper teamMemberMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private ProjectMapper projectMapper;

    @Mock
    private ReportMapper reportMapper;

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private ValueOperations<String, Object> valueOperations;

    private TeamService teamService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        TeamAccessService teamAccessService =
                new TeamAccessService(projectMapper, reportMapper, teamMemberMapper);
        teamService = new TeamServiceImpl(teamMapper, teamMemberMapper, userMapper,
                teamAccessService, redisTemplate, objectMapper);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @AfterEach
    void tearDown() {
        TeamContextHolder.clear();
    }

    @Test
    @DisplayName("创建团队时写入 owner 与 admin 成员, 并设置激活团队")
    void shouldCreateTeamAndAdminMember() {
        CreateTeamRequest request = new CreateTeamRequest();
        request.setName("产品团队");
        when(teamMapper.insert(any(Team.class))).thenAnswer(invocation -> {
            Team team = invocation.getArgument(0);
            team.setId(TEAM_ID);
            return 1;
        });
        when(teamMemberMapper.insert(any(TeamMember.class))).thenReturn(1);

        TeamVO result = teamService.create(USER_ID, request);

        ArgumentCaptor<Team> teamCaptor = ArgumentCaptor.forClass(Team.class);
        verify(teamMapper).insert(teamCaptor.capture());
        Team savedTeam = teamCaptor.getValue();
        assertThat(savedTeam.getOwnerUserId()).isEqualTo(USER_ID);
        assertThat(savedTeam.getPlan()).isEqualTo("free");
        assertThat(savedTeam.getBrandConfig()).isEqualTo("{}");

        ArgumentCaptor<TeamMember> memberCaptor = ArgumentCaptor.forClass(TeamMember.class);
        verify(teamMemberMapper).insert(memberCaptor.capture());
        TeamMember savedMember = memberCaptor.getValue();
        assertThat(savedMember.getTeamId()).isEqualTo(TEAM_ID);
        assertThat(savedMember.getUserId()).isEqualTo(USER_ID);
        assertThat(savedMember.getRole()).isEqualTo("admin");
        assertThat(savedMember.getStatus()).isEqualTo("active");
        assertThat(savedMember.getJoinedAt()).isNotNull();

        verify(valueOperations).set(Constants.ACTIVE_TEAM_PREFIX + USER_ID, String.valueOf(TEAM_ID));
        assertThat(result.getRole()).isEqualTo("admin");
        assertThat(result.getActive()).isTrue();
        assertThat(result.getMemberCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("默认团队只在没有 active 成员关系时创建")
    void shouldCreateDefaultTeamOnce() {
        User user = User.builder().id(USER_ID).nickname("小明").email("ming@example.com").build();
        when(teamMemberMapper.selectCount(any())).thenReturn(1L, 0L);
        when(teamMapper.insert(any(Team.class))).thenAnswer(invocation -> {
            Team team = invocation.getArgument(0);
            team.setId(TEAM_ID);
            return 1;
        });
        when(teamMemberMapper.insert(any(TeamMember.class))).thenReturn(1);

        // 已有 active 成员关系: 不重复创建
        teamService.ensureDefaultTeam(user);
        // 无 active 成员关系: 创建默认团队
        teamService.ensureDefaultTeam(user);

        ArgumentCaptor<Team> teamCaptor = ArgumentCaptor.forClass(Team.class);
        verify(teamMapper, times(1)).insert(teamCaptor.capture());
        assertThat(teamCaptor.getValue().getName()).isEqualTo("小明的团队");
        assertThat(teamCaptor.getValue().getOwnerUserId()).isEqualTo(USER_ID);
        verify(teamMemberMapper, times(1)).insert(any(TeamMember.class));
        verify(valueOperations).set(Constants.ACTIVE_TEAM_PREFIX + USER_ID, String.valueOf(TEAM_ID));
    }

    @Test
    @DisplayName("团队列表只返回 active 成员关系")
    void shouldListOnlyActiveTeams() {
        TeamMember active = member(TEAM_ID, USER_ID, "admin", "active");
        TeamMember removed = member(2L, USER_ID, "editor", "removed");
        when(teamMemberMapper.selectList(any())).thenReturn(List.of(active, removed));
        when(teamMapper.selectBatchIds(any())).thenReturn(List.of(team(TEAM_ID, USER_ID)));
        when(teamMemberMapper.selectCount(any())).thenReturn(1L);
        when(valueOperations.get(Constants.ACTIVE_TEAM_PREFIX + USER_ID)).thenReturn("1");

        List<TeamVO> teams = teamService.listMyTeams(USER_ID);

        assertThat(teams).hasSize(1);
        assertThat(teams.get(0).getId()).isEqualTo(TEAM_ID);
        assertThat(teams.get(0).getRole()).isEqualTo("admin");
        assertThat(teams.get(0).getActive()).isTrue();
        assertThat(teams.get(0).getMemberCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("非成员切换团队返回 8002")
    void shouldSwitchTeamOnlyForMember() {
        when(teamMemberMapper.selectOne(any())).thenReturn(null);

        BusinessException error = catchThrowableOfType(
                () -> teamService.switchTeam(USER_ID, TEAM_ID), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8002);
        verify(valueOperations, never()).set(any(), any());
    }

    @Test
    @DisplayName("viewer 不能修改成员角色, 返回 8004")
    void shouldRejectViewerRoleChange() {
        TeamContextHolder.set(new TeamContextHolder.TeamContext(USER_ID, TEAM_ID, Role.VIEWER));
        UpdateMemberRoleRequest request = new UpdateMemberRoleRequest();
        request.setRole("editor");

        BusinessException error = catchThrowableOfType(
                () -> teamService.updateRole(USER_ID, TEAM_ID, OTHER_USER_ID, request),
                BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8004);
        verify(teamMapper, never()).selectById(any());
    }

    @Test
    @DisplayName("owner 不能被降级, 返回 8012")
    void shouldPreventOwnerDemotion() {
        TeamContextHolder.set(new TeamContextHolder.TeamContext(USER_ID, TEAM_ID, Role.ADMIN));
        when(teamMemberMapper.selectOne(any())).thenReturn(member(TEAM_ID, USER_ID, "admin", "active"));
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team(TEAM_ID, USER_ID));
        UpdateMemberRoleRequest request = new UpdateMemberRoleRequest();
        request.setRole("viewer");

        BusinessException error = catchThrowableOfType(
                () -> teamService.updateRole(USER_ID, TEAM_ID, USER_ID, request), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8012);
        verify(teamMemberMapper, never()).updateById(any(TeamMember.class));
    }

    @Test
    @DisplayName("owner 不能被移除, 返回 8012")
    void shouldPreventOwnerRemoval() {
        TeamContextHolder.set(new TeamContextHolder.TeamContext(USER_ID, TEAM_ID, Role.ADMIN));
        when(teamMemberMapper.selectOne(any())).thenReturn(member(TEAM_ID, USER_ID, "admin", "active"));
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team(TEAM_ID, USER_ID));

        BusinessException error = catchThrowableOfType(
                () -> teamService.removeMember(USER_ID, TEAM_ID, USER_ID), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8012);
        verify(teamMemberMapper, never()).updateById(any(TeamMember.class));
    }

    @Test
    @DisplayName("owner 不能退出团队, 返回 8005")
    void shouldPreventOwnerLeave() {
        when(teamMemberMapper.selectOne(any())).thenReturn(member(TEAM_ID, USER_ID, "admin", "active"));
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team(TEAM_ID, USER_ID));

        BusinessException error = catchThrowableOfType(
                () -> teamService.leave(USER_ID, TEAM_ID), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8005);
        verify(teamMemberMapper, never()).updateById(any(TeamMember.class));
    }

    @Test
    @DisplayName("移除成员时置为 removed 并清理其激活团队")
    void shouldRemoveMemberAndClearActiveTeam() {
        TeamContextHolder.set(new TeamContextHolder.TeamContext(USER_ID, TEAM_ID, Role.ADMIN));
        TeamMember caller = member(TEAM_ID, USER_ID, "admin", "active");
        TeamMember target = member(TEAM_ID, OTHER_USER_ID, "editor", "active");
        when(teamMemberMapper.selectOne(any())).thenReturn(caller, target);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team(TEAM_ID, OWNER_ID));
        when(valueOperations.get(Constants.ACTIVE_TEAM_PREFIX + OTHER_USER_ID))
                .thenReturn(String.valueOf(TEAM_ID));

        teamService.removeMember(USER_ID, TEAM_ID, OTHER_USER_ID);

        assertThat(target.getStatus()).isEqualTo("removed");
        assertThat(target.getRemovedAt()).isNotNull();
        verify(teamMemberMapper).updateById(target);
        verify(redisTemplate).delete(Constants.ACTIVE_TEAM_PREFIX + OTHER_USER_ID);
    }

    @Test
    @DisplayName("admin 可以修改 editor 的角色")
    void shouldAllowAdminToManageEditor() {
        TeamContextHolder.set(new TeamContextHolder.TeamContext(USER_ID, TEAM_ID, Role.ADMIN));
        TeamMember caller = member(TEAM_ID, USER_ID, "admin", "active");
        TeamMember target = member(TEAM_ID, OTHER_USER_ID, "editor", "active");
        when(teamMemberMapper.selectOne(any())).thenReturn(caller, target);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team(TEAM_ID, OWNER_ID));
        UpdateMemberRoleRequest request = new UpdateMemberRoleRequest();
        request.setRole("viewer");

        teamService.updateRole(USER_ID, TEAM_ID, OTHER_USER_ID, request);

        assertThat(target.getRole()).isEqualTo("viewer");
        verify(teamMemberMapper).updateById(target);
    }

    @Test
    @DisplayName("非 owner 的 admin 不能修改另一个 admin, 返回 8004")
    void shouldRejectAdminManagingAnotherAdmin() {
        TeamContextHolder.set(new TeamContextHolder.TeamContext(USER_ID, TEAM_ID, Role.ADMIN));
        TeamMember caller = member(TEAM_ID, USER_ID, "admin", "active");
        TeamMember target = member(TEAM_ID, OTHER_USER_ID, "admin", "active");
        when(teamMemberMapper.selectOne(any())).thenReturn(caller, target);
        when(teamMapper.selectById(TEAM_ID)).thenReturn(team(TEAM_ID, OWNER_ID));
        UpdateMemberRoleRequest request = new UpdateMemberRoleRequest();
        request.setRole("viewer");

        BusinessException error = catchThrowableOfType(
                () -> teamService.updateRole(USER_ID, TEAM_ID, OTHER_USER_ID, request),
                BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8004);
        verify(teamMemberMapper, never()).updateById(any(TeamMember.class));
    }

    private Team team(Long id, Long ownerUserId) {
        return Team.builder()
                .id(id)
                .name("团队" + id)
                .ownerUserId(ownerUserId)
                .plan("free")
                .brandConfig("{}")
                .build();
    }

    private TeamMember member(Long teamId, Long userId, String role, String status) {
        return TeamMember.builder()
                .teamId(teamId)
                .userId(userId)
                .role(role)
                .status(status)
                .build();
    }
}
