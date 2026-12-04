package com.marketai.backend.security;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.Project;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.mapper.ProjectMapper;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.TeamMemberMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@DisplayName("团队资源访问校验单元测试")
@ExtendWith(MockitoExtension.class)
class TeamAccessServiceTest {

    private static final Long USER_ID = 10L;
    private static final Long TEAM_ID = 1L;

    @Mock
    private ProjectMapper projectMapper;

    @Mock
    private ReportMapper reportMapper;

    @Mock
    private TeamMemberMapper teamMemberMapper;

    private TeamAccessService teamAccessService;

    @BeforeEach
    void setUp() {
        teamAccessService = new TeamAccessService(projectMapper, reportMapper, teamMemberMapper);
        TeamContextHolder.set(new TeamContextHolder.TeamContext(USER_ID, TEAM_ID, Role.ADMIN));
    }

    @AfterEach
    void tearDown() {
        TeamContextHolder.clear();
    }

    @Test
    @DisplayName("跨团队项目返回 8002")
    void shouldRejectProjectFromOtherTeam() {
        when(projectMapper.selectById(5L)).thenReturn(project(2L));

        BusinessException error = catchThrowableOfType(
                () -> teamAccessService.requireProject(5L, Role.VIEWER), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8002);
    }

    @Test
    @DisplayName("跨团队报告返回 8002")
    void shouldRejectReportFromOtherTeam() {
        when(reportMapper.selectById(6L)).thenReturn(report(2L));

        BusinessException error = catchThrowableOfType(
                () -> teamAccessService.requireReport(6L, Role.VIEWER), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8002);
    }

    @Test
    @DisplayName("viewer 不能执行 editor 操作，返回 8004")
    void shouldRejectViewerForEditorRole() {
        TeamContextHolder.set(new TeamContextHolder.TeamContext(USER_ID, TEAM_ID, Role.VIEWER));
        when(projectMapper.selectById(5L)).thenReturn(project(TEAM_ID));

        BusinessException error = catchThrowableOfType(
                () -> teamAccessService.requireProject(5L, Role.EDITOR), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8004);
    }

    @Test
    @DisplayName("admin 满足 editor 要求")
    void shouldAllowAdminForEditorRole() {
        Project project = project(TEAM_ID);
        when(projectMapper.selectById(5L)).thenReturn(project);

        Project result = teamAccessService.requireProject(5L, Role.EDITOR);

        assertThat(result).isSameAs(project);
    }

    @Test
    @DisplayName("同团队项目正常返回")
    void shouldReturnProjectWhenSameTeam() {
        Project project = project(TEAM_ID);
        when(projectMapper.selectById(5L)).thenReturn(project);

        Project result = teamAccessService.requireProject(5L, Role.VIEWER);

        assertThat(result).isSameAs(project);
    }

    @Test
    @DisplayName("项目不存在返回 2001")
    void shouldRejectMissingProject() {
        when(projectMapper.selectById(404L)).thenReturn(null);

        BusinessException error = catchThrowableOfType(
                () -> teamAccessService.requireProject(404L, Role.VIEWER), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(2001);
    }

    @Test
    @DisplayName("非 active 成员返回 8002")
    void shouldRejectNonActiveMember() {
        when(teamMemberMapper.selectOne(any())).thenReturn(null);

        BusinessException error = catchThrowableOfType(
                () -> teamAccessService.requireMember(TEAM_ID, USER_ID), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8002);
    }

    @Test
    @DisplayName("无团队上下文时校验角色返回 8010")
    void shouldRejectRoleCheckWithoutContext() {
        TeamContextHolder.clear();

        BusinessException error = catchThrowableOfType(
                () -> teamAccessService.requireTeamRole(TEAM_ID, Role.VIEWER), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8010);
    }

    @Test
    @DisplayName("团队上下文与目标团队不一致返回 8002")
    void shouldRejectRoleCheckForOtherTeam() {
        BusinessException error = catchThrowableOfType(
                () -> teamAccessService.requireTeamRole(2L, Role.VIEWER), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8002);
    }

    private Project project(Long teamId) {
        return Project.builder().id(5L).teamId(teamId).build();
    }

    private Report report(Long teamId) {
        return Report.builder().id(6L).teamId(teamId).build();
    }
}
