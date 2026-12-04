package com.marketai.backend.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.marketai.backend.ai.persona.PersonaGenerator;
import com.marketai.backend.ai.persona.PersonaTaskQueue;
import com.marketai.backend.ai.persona.dto.PersonaGenerateRequest;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.dto.persona.UpdatePersonaRequest;
import com.marketai.backend.entity.AnalysisTask;
import com.marketai.backend.entity.Persona;
import com.marketai.backend.entity.Project;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.AnalysisTaskMapper;
import com.marketai.backend.mapper.PersonaMapper;
import com.marketai.backend.mapper.ProjectMapper;
import com.marketai.backend.security.TeamAccessService;
import com.marketai.backend.vo.persona.CreatePersonaTaskResponse;
import com.marketai.backend.vo.persona.PersonaTaskStatusVO;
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
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("PersonaServiceImpl 单元测试")
class PersonaServiceImplTest {

    @Mock private AnalysisTaskMapper taskMapper;
    @Mock private PersonaMapper      personaMapper;
    @Mock private ProjectMapper      projectMapper;
    @Mock private PersonaTaskQueue   taskQueue;
    @Mock private PersonaGenerator   generator;
    @Mock private TeamAccessService  teamAccessService;

    @InjectMocks
    private PersonaServiceImpl personaService;

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    private static final Long USER_ID    = 1L;
    private static final Long PROJECT_ID = 10L;

    private User    user;
    private Project project;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(personaService, "objectMapper", objectMapper);

        user = new User();
        user.setId(USER_ID);

        project = new Project();
        project.setId(PROJECT_ID);
        project.setUserId(USER_ID);
        project.setTeamId(100L);
        project.setName("测试项目");
        project.setKeywords(List.of("AI客服"));
    }

    private PersonaGenerateRequest generateRequest() {
        PersonaGenerateRequest req = new PersonaGenerateRequest();
        req.setProjectId(PROJECT_ID);
        req.setCount(4);
        return req;
    }

    @Test
    @DisplayName("团队编辑者生成画像 — 任务归属当前用户且入队")
    void shouldCreateTaskForEditor() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project);
        when(taskMapper.countActiveTasks(USER_ID, "persona")).thenReturn(0);
        when(taskMapper.insert(any())).thenReturn(1);

        CreatePersonaTaskResponse resp = personaService.createTask(generateRequest(), user);

        assertThat(resp.getStatus()).isEqualTo("pending");
        verify(teamAccessService).requireProject(PROJECT_ID, Role.EDITOR);
        verify(taskQueue).enqueue(any());

        ArgumentCaptor<AnalysisTask> captor = ArgumentCaptor.forClass(AnalysisTask.class);
        verify(taskMapper).insert(captor.capture());
        // userId 仍是任务创建者, 用于每用户并发限制
        assertThat(captor.getValue().getUserId()).isEqualTo(USER_ID);
        assertThat(captor.getValue().getProjectId()).isEqualTo(PROJECT_ID);
        assertThat(captor.getValue().getTaskType()).isEqualTo("persona");
    }

    @Test
    @DisplayName("每用户并发上限仍按创建者统计 — 达 3 个返回 4003")
    void shouldKeepPerUserTaskLimit() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project);
        when(taskMapper.countActiveTasks(USER_ID, "persona")).thenReturn(3);

        assertThatThrownBy(() -> personaService.createTask(generateRequest(), user))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 4003);

        verify(taskMapper, never()).insert(any());
    }

    @Test
    @DisplayName("viewer 不能生成画像 — 返回 8004 且不入队")
    void shouldRejectViewerGenerate() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN));

        assertThatThrownBy(() -> personaService.createTask(generateRequest(), user))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8004);

        verify(taskMapper, never()).insert(any());
        verify(taskQueue, never()).enqueue(any());
    }

    @Test
    @DisplayName("跨团队项目生成画像 — 返回 8002")
    void shouldRejectCrossTeamGenerate() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        assertThatThrownBy(() -> personaService.createTask(generateRequest(), user))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8002);

        verify(taskMapper, never()).insert(any());
    }

    @Test
    @DisplayName("任务状态按团队可见 — 非创建者也能读取")
    void shouldExposeTaskToTeamMembers() {
        AnalysisTask task = AnalysisTask.builder()
                .id(1L).userId(999L).projectId(PROJECT_ID)
                .taskType("persona").status("completed").progress(100)
                .build();
        when(taskMapper.selectById(1L)).thenReturn(task);
        when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER)).thenReturn(project);

        PersonaTaskStatusVO vo = personaService.getTaskStatus(1L, user);

        assertThat(vo.getStatus()).isEqualTo("completed");
        assertThat(vo.getProjectId()).isEqualTo(PROJECT_ID);
        verify(teamAccessService).requireProject(PROJECT_ID, Role.VIEWER);
    }

    @Test
    @DisplayName("画像列表按团队可见 — 使用 VIEWER 校验")
    void shouldListPersonasWithViewerRole() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER)).thenReturn(project);
        when(personaMapper.selectList(any())).thenReturn(List.of());

        assertThat(personaService.listProjectPersonas(PROJECT_ID, user)).isEmpty();

        verify(teamAccessService).requireProject(PROJECT_ID, Role.VIEWER);
    }

    @Test
    @DisplayName("viewer 不能更新画像 — 返回 8004")
    void shouldRejectViewerUpdate() {
        Persona persona = Persona.builder().id(5L).projectId(PROJECT_ID).name("小王").build();
        when(personaMapper.selectById(5L)).thenReturn(persona);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN));

        UpdatePersonaRequest req = new UpdatePersonaRequest();
        req.setName("新名字");

        assertThatThrownBy(() -> personaService.updatePersona(5L, req, user))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8004);

        verify(personaMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("viewer 不能删除画像 — 返回 8004")
    void shouldRejectViewerDelete() {
        Persona persona = Persona.builder().id(5L).projectId(PROJECT_ID).name("小王").build();
        when(personaMapper.selectById(5L)).thenReturn(persona);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN));

        assertThatThrownBy(() -> personaService.deletePersona(5L, user))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8004);

        verify(personaMapper, never()).deleteById(any(Long.class));
    }

    @Test
    @DisplayName("编辑者更新画像 — 通过团队校验")
    void shouldAllowEditorUpdate() {
        Persona persona = Persona.builder().id(5L).projectId(PROJECT_ID).name("小王").build();
        when(personaMapper.selectById(5L)).thenReturn(persona);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project);
        when(personaMapper.updateById(any())).thenReturn(1);

        UpdatePersonaRequest req = new UpdatePersonaRequest();
        req.setName("新名字");

        assertThatNoException().isThrownBy(() -> personaService.updatePersona(5L, req, user));
        verify(teamAccessService).requireProject(PROJECT_ID, Role.EDITOR);
        assertThat(persona.getName()).isEqualTo("新名字");
    }
}
