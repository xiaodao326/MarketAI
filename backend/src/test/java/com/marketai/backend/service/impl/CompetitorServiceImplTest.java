package com.marketai.backend.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.marketai.backend.ai.competitor.CompetitorAnalyzer;
import com.marketai.backend.ai.competitor.CompetitorTaskQueue;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.dto.competitor.AnalyzeCompetitorsRequest;
import com.marketai.backend.dto.competitor.UpdateCompetitorRequest;
import com.marketai.backend.entity.AnalysisTask;
import com.marketai.backend.entity.Competitor;
import com.marketai.backend.entity.Project;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.AnalysisTaskMapper;
import com.marketai.backend.mapper.CompetitorMapper;
import com.marketai.backend.mapper.CompetitorReportMapper;
import com.marketai.backend.mapper.ProjectMapper;
import com.marketai.backend.security.TeamAccessService;
import com.marketai.backend.vo.competitor.AnalyzeCompetitorsResponse;
import com.marketai.backend.vo.competitor.CompetitorTaskStatusVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("CompetitorServiceImpl 单元测试")
class CompetitorServiceImplTest {

    @Mock private AnalysisTaskMapper     taskMapper;
    @Mock private CompetitorMapper       competitorMapper;
    @Mock private CompetitorReportMapper reportMapper;
    @Mock private ProjectMapper          projectMapper;
    @Mock private CompetitorTaskQueue    taskQueue;
    @Mock private CompetitorAnalyzer     analyzer;
    @Mock private TeamAccessService      teamAccessService;

    @InjectMocks
    private CompetitorServiceImpl competitorService;

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    private static final Long USER_ID    = 1L;
    private static final Long PROJECT_ID = 10L;

    private User    user;
    private Project project;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(competitorService, "objectMapper", objectMapper);

        user = new User();
        user.setId(USER_ID);

        project = new Project();
        project.setId(PROJECT_ID);
        project.setUserId(USER_ID);
        project.setTeamId(100L);
        project.setName("测试项目");
        project.setCompetitors(List.of("竞品A", "竞品B"));
    }

    private AnalyzeCompetitorsRequest analyzeRequest() {
        AnalyzeCompetitorsRequest req = new AnalyzeCompetitorsRequest();
        req.setProjectId(PROJECT_ID);
        return req;
    }

    @Test
    @DisplayName("团队编辑者触发分析 — 任务归属当前用户且入队")
    void shouldCreateTaskForEditor() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project);
        when(taskMapper.countActiveTasks(USER_ID, "competitor")).thenReturn(0);
        when(taskMapper.insert(any())).thenReturn(1);

        AnalyzeCompetitorsResponse resp = competitorService.createTask(analyzeRequest(), user);

        assertThat(resp.getStatus()).isEqualTo("pending");
        verify(teamAccessService).requireProject(PROJECT_ID, Role.EDITOR);
        verify(taskQueue).enqueue(any());

        ArgumentCaptor<AnalysisTask> captor = ArgumentCaptor.forClass(AnalysisTask.class);
        verify(taskMapper).insert(captor.capture());
        // userId 仍是任务创建者, 用于每用户并发限制
        assertThat(captor.getValue().getUserId()).isEqualTo(USER_ID);
        assertThat(captor.getValue().getProjectId()).isEqualTo(PROJECT_ID);
    }

    @Test
    @DisplayName("每用户并发上限仍按创建者统计 — 达 3 个返回 5003")
    void shouldKeepPerUserTaskLimit() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project);
        when(taskMapper.countActiveTasks(USER_ID, "competitor")).thenReturn(3);

        assertThatThrownBy(() -> competitorService.createTask(analyzeRequest(), user))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 5003);

        verify(taskMapper, never()).insert(any());
    }

    @Test
    @DisplayName("viewer 不能触发分析 — 返回 8004 且不入队")
    void shouldRejectViewerAnalyze() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN));

        assertThatThrownBy(() -> competitorService.createTask(analyzeRequest(), user))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8004);

        verify(taskMapper, never()).insert(any());
        verify(taskQueue, never()).enqueue(any());
    }

    @Test
    @DisplayName("跨团队项目触发分析 — 返回 8002")
    void shouldRejectCrossTeamAnalyze() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        assertThatThrownBy(() -> competitorService.createTask(analyzeRequest(), user))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8002);

        verify(taskMapper, never()).insert(any());
    }

    @Test
    @DisplayName("任务状态按团队可见 — 非创建者也能读取")
    void shouldExposeTaskToTeamMembers() {
        AnalysisTask task = AnalysisTask.builder()
                .id(1L).userId(999L).projectId(PROJECT_ID)
                .taskType("competitor").status("completed").progress(100)
                .build();
        when(taskMapper.selectById(1L)).thenReturn(task);
        when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER)).thenReturn(project);

        CompetitorTaskStatusVO vo = competitorService.getTaskStatus(1L, user);

        assertThat(vo.getStatus()).isEqualTo("completed");
        assertThat(vo.getProjectId()).isEqualTo(PROJECT_ID);
        verify(teamAccessService).requireProject(PROJECT_ID, Role.VIEWER);
    }

    @Test
    @DisplayName("竞品列表按团队可见 — 使用 VIEWER 校验")
    void shouldListCompetitorsWithViewerRole() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER)).thenReturn(project);
        when(competitorMapper.selectList(any())).thenReturn(List.of());

        assertThat(competitorService.listProjectCompetitors(PROJECT_ID, user)).isEmpty();

        verify(teamAccessService).requireProject(PROJECT_ID, Role.VIEWER);
    }

    @Test
    @DisplayName("功能矩阵按团队可见 — 使用 VIEWER 校验")
    void shouldReadMatrixWithViewerRole() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER)).thenReturn(project);
        when(reportMapper.selectOne(any())).thenReturn(null);

        assertThat(competitorService.getFeatureMatrix(PROJECT_ID, user).isHasReport()).isFalse();

        verify(teamAccessService).requireProject(PROJECT_ID, Role.VIEWER);
    }

    @Test
    @DisplayName("viewer 不能更新竞品 — 返回 8004")
    void shouldRejectViewerUpdate() {
        Competitor competitor = Competitor.builder()
                .id(5L).projectId(PROJECT_ID).name("竞品A").build();
        when(competitorMapper.selectById(5L)).thenReturn(competitor);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN));

        UpdateCompetitorRequest req = new UpdateCompetitorRequest();
        req.setName("新名字");

        assertThatThrownBy(() -> competitorService.updateCompetitor(5L, req, user))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8004);

        verify(competitorMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("编辑者更新竞品 — 通过团队校验")
    void shouldAllowEditorUpdate() {
        Competitor competitor = Competitor.builder()
                .id(5L).projectId(PROJECT_ID).name("竞品A").build();
        when(competitorMapper.selectById(5L)).thenReturn(competitor);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project);
        when(competitorMapper.updateById(any())).thenReturn(1);

        UpdateCompetitorRequest req = new UpdateCompetitorRequest();
        req.setName("新名字");

        competitorService.updateCompetitor(5L, req, user);

        verify(teamAccessService).requireProject(PROJECT_ID, Role.EDITOR);
        assertThat(competitor.getName()).isEqualTo("新名字");
    }
}
