package com.marketai.backend.board;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.metadata.TableFieldInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.marketai.backend.board.dto.CreateBoardTaskRequest;
import com.marketai.backend.board.dto.MoveBoardTaskRequest;
import com.marketai.backend.board.dto.UpdateBoardTaskRequest;
import com.marketai.backend.board.entity.BoardTask;
import com.marketai.backend.board.event.BoardActivityEvent;
import com.marketai.backend.board.event.BoardActivityPublisher;
import com.marketai.backend.board.mapper.BoardCommentMapper;
import com.marketai.backend.board.mapper.BoardTaskMapper;
import com.marketai.backend.board.service.impl.BoardTaskServiceImpl;
import com.marketai.backend.board.vo.BoardCommentCountVO;
import com.marketai.backend.board.vo.BoardTaskVO;
import com.marketai.backend.board.vo.MoveTaskResultVO;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.Competitor;
import com.marketai.backend.entity.Persona;
import com.marketai.backend.entity.Project;
import com.marketai.backend.entity.Report;
import com.marketai.backend.mapper.CompetitorMapper;
import com.marketai.backend.mapper.PersonaMapper;
import com.marketai.backend.mapper.ProjectMapper;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.TeamMemberMapper;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.security.TeamAccessService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("看板任务服务")
class BoardTaskServiceImplTest {

    private static final Long PROJECT_ID = 100L;
    private static final Long TEAM_ID = 10L;
    private static final Long USER_ID = 1L;
    private static final Long TASK_ID = 50L;

    @Mock
    private BoardTaskMapper taskMapper;

    @Mock
    private BoardCommentMapper commentMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private ReportMapper reportMapper;

    @Mock
    private PersonaMapper personaMapper;

    @Mock
    private CompetitorMapper competitorMapper;

    @Mock
    private ProjectMapper projectMapper;

    @Mock
    private TeamMemberMapper teamMemberMapper;

    @Mock
    private TeamAccessService teamAccessService;

    @Mock
    private BoardActivityPublisher activityPublisher;

    private BoardTaskServiceImpl service;

    @BeforeAll
    static void initTableInfo() {
        // LambdaQueryWrapper 与 updateStrategy 断言需要实体列缓存，这里手动初始化 BoardTask 的 TableInfo
        MybatisConfiguration configuration = new MybatisConfiguration();
        GlobalConfigUtils.setGlobalConfig(configuration,
                new GlobalConfig().setDbConfig(new GlobalConfig.DbConfig()));
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(configuration, ""), BoardTask.class);
    }

    @BeforeEach
    void setUp() {
        service = new BoardTaskServiceImpl(taskMapper, commentMapper, userMapper,
                reportMapper, personaMapper, competitorMapper, projectMapper,
                teamMemberMapper, teamAccessService, activityPublisher);
        // 写路径都会检查影响行数；默认模拟成功，个别测试再覆盖为 0 验证冲突分支
        lenient().when(taskMapper.updateById(any())).thenReturn(1);
        lenient().when(taskMapper.update(any(), any())).thenReturn(1);
    }

    @Test
    @DisplayName("列表始终返回四个固定状态键")
    void listGrouped_returnsFixedKeysEvenWhenEmpty() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER)).thenReturn(project());
        when(taskMapper.selectList(any())).thenReturn(List.of());

        Map<String, List<BoardTaskVO>> result = service.listGrouped(PROJECT_ID);

        assertThat(result.keySet()).containsExactly("todo", "in_progress", "review", "done");
        assertThat(result.values()).allMatch(List::isEmpty);
    }

    @Test
    @DisplayName("同列按 position 再按 id 升序")
    void listGrouped_sortsByPositionThenId() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER)).thenReturn(project());
        // 输入置乱：todo: id=2/position=1000, id=1/position=1000, id=3/position=2000
        when(taskMapper.selectList(any())).thenReturn(List.of(
                task(2L, "todo", 1000, null),
                task(1L, "todo", 1000, null),
                task(3L, "todo", 2000, null)));

        Map<String, List<BoardTaskVO>> result = service.listGrouped(PROJECT_ID);

        assertThat(result.get("todo")).extracting(BoardTaskVO::getId)
                .containsExactly(1L, 2L, 3L);
    }

    @Test
    @DisplayName("填充负责人、创建者、评论数与子任务数")
    void listGrouped_mapsUsersAndCounts() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER)).thenReturn(project());
        // 任务 A(position 1000, assignee 7) + 子任务 A2(parent=A)
        BoardTask a = task(1L, "todo", 1000, null);
        a.setAssigneeId(7L);
        a.setCreatedByUserId(8L);
        BoardTask a2 = task(2L, "todo", 2000, 1L);
        a2.setCreatedByUserId(8L);
        when(taskMapper.selectList(any())).thenReturn(List.of(a, a2));

        when(commentMapper.countByTaskIds(anyList()))
                .thenReturn(List.of(new BoardCommentCountVO(1L, 2L)));
        when(userMapper.selectBatchIds(anyCollection())).thenReturn(List.of(
                user(7L, "负责人"),
                user(8L, "创建者")));

        Map<String, List<BoardTaskVO>> result = service.listGrouped(PROJECT_ID);

        BoardTaskVO taskA = result.get("todo").stream()
                .filter(vo -> vo.getId().equals(1L))
                .findFirst()
                .orElseThrow();
        assertThat(taskA.getAssignee().getId()).isEqualTo(7L);
        assertThat(taskA.getCreatedBy().getId()).isEqualTo(8L);
        assertThat(taskA.getCommentCount()).isEqualTo(2L);
        assertThat(taskA.getSubtaskCount()).isEqualTo(1L);
    }

    @Test
    @DisplayName("跨团队项目返回 8002")
    void listGrouped_rejectsCrossTeamProject() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        assertThatThrownBy(() -> service.listGrouped(PROJECT_ID))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8002));
    }

    @Test
    @DisplayName("创建任务使用默认枚举值并追加 position")
    void create_defaultsAndAppendsPosition() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        // 同项目同状态已有最大 position=2000
        when(taskMapper.selectOne(any())).thenReturn(BoardTask.builder().position(2000).build());
        when(taskMapper.insert(any())).thenAnswer(invocation -> {
            BoardTask inserted = invocation.getArgument(0);
            inserted.setId(TASK_ID);
            return 1;
        });

        BoardTaskVO vo = service.create(USER_ID, createRequest(null));

        ArgumentCaptor<BoardTask> insertCaptor = ArgumentCaptor.forClass(BoardTask.class);
        verify(taskMapper).insert(insertCaptor.capture());
        BoardTask inserted = insertCaptor.getValue();
        assertThat(inserted.getTeamId()).isEqualTo(TEAM_ID);
        assertThat(inserted.getProjectId()).isEqualTo(PROJECT_ID);
        assertThat(inserted.getCreatedByUserId()).isEqualTo(USER_ID);
        assertThat(inserted.getStatus()).isEqualTo("todo");
        assertThat(inserted.getCategory()).isEqualTo("research");
        assertThat(inserted.getPriority()).isEqualTo("normal");
        assertThat(inserted.getPosition()).isEqualTo(3000);
        assertThat(inserted.getAiAssisted()).isFalse();

        ArgumentCaptor<BoardActivityEvent> eventCaptor = ArgumentCaptor.forClass(BoardActivityEvent.class);
        verify(activityPublisher).publish(eventCaptor.capture());
        BoardActivityEvent event = eventCaptor.getValue();
        assertThat(event.getAction()).isEqualTo("created");
        assertThat(event.getWsType()).isEqualTo("task_created");
        assertThat(event.getEntityId()).isEqualTo(vo.getId()).isEqualTo(TASK_ID);
        assertThat(event.getPayload()).isSameAs(vo);
        assertThat(event.getActorUserId()).isEqualTo(USER_ID);
        assertThat(event.getTeamId()).isEqualTo(TEAM_ID);
        // 写操作响应必须携带非空时间戳，否则前端排序/展示会出错
        assertThat(vo.getCreatedAt()).isNotNull();
        assertThat(vo.getUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("负责人必须是团队 active 成员，否则 8003")
    void create_rejectsNonMemberAssignee() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        when(teamMemberMapper.selectOne(any())).thenReturn(null);
        CreateBoardTaskRequest request = createRequest(null);
        request.setAssigneeId(99L);

        assertThatThrownBy(() -> service.create(USER_ID, request))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8003));
        verify(taskMapper, org.mockito.Mockito.never()).insert(any());
    }

    @Test
    @DisplayName("父任务必须属于同一项目，跨项目返回 400")
    void create_rejectsParentFromAnotherProject() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        when(taskMapper.selectById(77L)).thenReturn(BoardTask.builder()
                .id(77L).projectId(999L).build());
        CreateBoardTaskRequest request = createRequest(null);
        request.setParentTaskId(77L);

        assertThatThrownBy(() -> service.create(USER_ID, request))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(400));
    }

    @Test
    @DisplayName("关联报告必须属于同一团队，否则 8002")
    void create_rejectsRelatedReportOfAnotherTeam() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        when(reportMapper.selectById(5L)).thenReturn(Report.builder()
                .id(5L).projectId(PROJECT_ID).teamId(99L).build());
        CreateBoardTaskRequest request = createRequest(null);
        request.setRelatedReportId(5L);

        assertThatThrownBy(() -> service.create(USER_ID, request))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8002));
    }

    @Test
    @DisplayName("关联画像跨团队返回 8002")
    void create_rejectsRelatedPersonaOfAnotherTeam() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        when(personaMapper.selectById(12L)).thenReturn(Persona.builder()
                .id(12L).projectId(999L).build());
        when(projectMapper.selectById(999L)).thenReturn(Project.builder()
                .id(999L).teamId(99L).build());
        CreateBoardTaskRequest request = createRequest(null);
        request.setRelatedPersonaId(12L);

        assertThatThrownBy(() -> service.create(USER_ID, request))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8002));
    }

    @Test
    @DisplayName("关联画像同团队不同项目返回 400")
    void create_rejectsRelatedPersonaOfAnotherProject() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        when(personaMapper.selectById(12L)).thenReturn(Persona.builder()
                .id(12L).projectId(888L).build());
        when(projectMapper.selectById(888L)).thenReturn(Project.builder()
                .id(888L).teamId(TEAM_ID).build());
        CreateBoardTaskRequest request = createRequest(null);
        request.setRelatedPersonaId(12L);

        assertThatThrownBy(() -> service.create(USER_ID, request))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(400));
    }

    @Test
    @DisplayName("关联竞品跨团队返回 8002")
    void create_rejectsRelatedCompetitorOfAnotherTeam() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        when(competitorMapper.selectById(13L)).thenReturn(Competitor.builder()
                .id(13L).projectId(999L).build());
        when(projectMapper.selectById(999L)).thenReturn(Project.builder()
                .id(999L).teamId(99L).build());
        CreateBoardTaskRequest request = createRequest(null);
        request.setRelatedCompetitorId(13L);

        assertThatThrownBy(() -> service.create(USER_ID, request))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8002));
    }

    @Test
    @DisplayName("关联竞品同团队不同项目返回 400")
    void create_rejectsRelatedCompetitorOfAnotherProject() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        when(competitorMapper.selectById(13L)).thenReturn(Competitor.builder()
                .id(13L).projectId(888L).build());
        when(projectMapper.selectById(888L)).thenReturn(Project.builder()
                .id(888L).teamId(TEAM_ID).build());
        CreateBoardTaskRequest request = createRequest(null);
        request.setRelatedCompetitorId(13L);

        assertThatThrownBy(() -> service.create(USER_ID, request))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(400));
    }

    @Test
    @DisplayName("创建为 done 时写入 completedAt")
    void create_setsCompletedAtWhenDone() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());

        service.create(USER_ID, createRequest("done"));

        ArgumentCaptor<BoardTask> insertCaptor = ArgumentCaptor.forClass(BoardTask.class);
        verify(taskMapper).insert(insertCaptor.capture());
        assertThat(insertCaptor.getValue().getCompletedAt()).isNotNull();
    }

    @Test
    @DisplayName("更新全量覆盖并清空 null 字段")
    void update_replacesAllEditableFieldsAndClearsNulls() {
        BoardTask existing = existingTask("todo");
        when(taskMapper.selectById(TASK_ID)).thenReturn(existing);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        UpdateBoardTaskRequest request = updateRequest("in_progress");

        BoardTaskVO vo = service.update(USER_ID, TASK_ID, request);

        verify(taskMapper).updateById(existing);
        assertThat(vo.getCreatedAt()).isNotNull();
        assertThat(vo.getUpdatedAt()).isNotNull();
        assertThat(existing.getTitle()).isEqualTo("新标题");
        assertThat(existing.getStatus()).isEqualTo("in_progress");
        assertThat(existing.getCategory()).isEqualTo("competitor");
        assertThat(existing.getPriority()).isEqualTo("high");
        assertThat(existing.getAiAssisted()).isTrue();
        // 请求中为 null 的可空字段必须真正清空
        assertThat(existing.getDescription()).isNull();
        assertThat(existing.getAssigneeId()).isNull();
        assertThat(existing.getDueDate()).isNull();
        assertThat(existing.getParentTaskId()).isNull();
        assertThat(existing.getRelatedReportId()).isNull();
        assertThat(existing.getRelatedPersonaId()).isNull();
        assertThat(existing.getRelatedCompetitorId()).isNull();
        // 不可变字段保持不变
        assertThat(existing.getTeamId()).isEqualTo(TEAM_ID);
        assertThat(existing.getProjectId()).isEqualTo(PROJECT_ID);
        assertThat(existing.getCreatedByUserId()).isEqualTo(USER_ID);
        assertThat(existing.getPosition()).isEqualTo(1000);
    }

    @Test
    @DisplayName("可清空字段的更新策略必须为 ALWAYS")
    void update_nullableFieldsUseAlwaysUpdateStrategy() {
        // 防止 MyBatis-Plus 默认 NOT_NULL 策略导致 null 清空不落库
        TableInfo tableInfo = TableInfoHelper.getTableInfo(BoardTask.class);
        assertThat(tableInfo).isNotNull();
        assertThat(updateStrategyOf(tableInfo, "description")).isEqualTo(FieldStrategy.ALWAYS);
        assertThat(updateStrategyOf(tableInfo, "assigneeId")).isEqualTo(FieldStrategy.ALWAYS);
        assertThat(updateStrategyOf(tableInfo, "dueDate")).isEqualTo(FieldStrategy.ALWAYS);
        assertThat(updateStrategyOf(tableInfo, "parentTaskId")).isEqualTo(FieldStrategy.ALWAYS);
        assertThat(updateStrategyOf(tableInfo, "relatedReportId")).isEqualTo(FieldStrategy.ALWAYS);
        assertThat(updateStrategyOf(tableInfo, "relatedPersonaId")).isEqualTo(FieldStrategy.ALWAYS);
        assertThat(updateStrategyOf(tableInfo, "relatedCompetitorId")).isEqualTo(FieldStrategy.ALWAYS);
        assertThat(updateStrategyOf(tableInfo, "completedAt")).isEqualTo(FieldStrategy.ALWAYS);
    }

    @Test
    @DisplayName("更新为 done 写入 completedAt 并发布 completed 事件")
    void update_toDoneSetsCompletedAtAndPublishesCompleted() {
        BoardTask existing = existingTask("in_progress");
        when(taskMapper.selectById(TASK_ID)).thenReturn(existing);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());

        service.update(USER_ID, TASK_ID, updateRequest("done"));

        assertThat(existing.getCompletedAt()).isNotNull();
        ArgumentCaptor<BoardActivityEvent> captor = ArgumentCaptor.forClass(BoardActivityEvent.class);
        verify(activityPublisher).publish(captor.capture());
        BoardActivityEvent event = captor.getValue();
        assertThat(event.getAction()).isEqualTo("completed");
        assertThat(event.getWsType()).isEqualTo("task_updated");
        assertThat(event.getMetadata())
                .containsEntry("oldStatus", "in_progress")
                .containsEntry("newStatus", "done")
                .containsEntry("status", "done")
                .containsEntry("title", "新标题");
    }

    @Test
    @DisplayName("离开 done 清空 completedAt")
    void update_leavingDoneClearsCompletedAt() {
        BoardTask existing = existingTask("done");
        existing.setCompletedAt(java.time.LocalDateTime.now());
        existing.setAssigneeId(null);
        when(taskMapper.selectById(TASK_ID)).thenReturn(existing);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        UpdateBoardTaskRequest request = updateRequest("review");

        service.update(USER_ID, TASK_ID, request);

        assertThat(existing.getCompletedAt()).isNull();
    }

    @Test
    @DisplayName("更新不存在的任务返回 8014")
    void update_missingTaskReturns8014() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(null);

        assertThatThrownBy(() -> service.update(USER_ID, TASK_ID, updateRequest("todo")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8014));
    }

    @Test
    @DisplayName("更新影响 0 行时返回 8014，不广播不存在的任务")
    void update_zeroAffectedRowsReturns8014() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(existingTask("todo"));
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        when(taskMapper.updateById(any())).thenReturn(0);

        assertThatThrownBy(() -> service.update(USER_ID, TASK_ID, updateRequest("in_progress")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8014));
        verify(activityPublisher, never()).publish(any());
    }

    @Test
    @DisplayName("不可变列使用 NEVER 更新策略，update SQL 不包含 position/updated_at")
    void update_invariantColumnsUseNeverUpdateStrategy() {
        TableInfo tableInfo = TableInfoHelper.getTableInfo(BoardTask.class);
        assertThat(tableInfo).isNotNull();
        assertThat(updateStrategyOf(tableInfo, "teamId")).isEqualTo(FieldStrategy.NEVER);
        assertThat(updateStrategyOf(tableInfo, "projectId")).isEqualTo(FieldStrategy.NEVER);
        assertThat(updateStrategyOf(tableInfo, "createdByUserId")).isEqualTo(FieldStrategy.NEVER);
        assertThat(updateStrategyOf(tableInfo, "position")).isEqualTo(FieldStrategy.NEVER);
        assertThat(updateStrategyOf(tableInfo, "createdAt")).isEqualTo(FieldStrategy.NEVER);
        assertThat(updateStrategyOf(tableInfo, "updatedAt")).isEqualTo(FieldStrategy.NEVER);

        // getAllSqlSet 生成 updateById 的 SET 子句；NEVER 字段不会出现
        String updateSetSql = tableInfo.getAllSqlSet(false, null);
        assertThat(updateSetSql)
                .doesNotContain("position")
                .doesNotContain("updated_at")
                .doesNotContain("created_at")
                .doesNotContain("team_id")
                .doesNotContain("project_id")
                .doesNotContain("created_by_user_id");
        // 可编辑字段仍然出现在 SET 子句中
        assertThat(updateSetSql).contains("title", "status", "description");
    }

    // ==================== move ====================

    @Test
    @DisplayName("移动到空列使用 1000")
    void move_toEmptyColumnUses1000() {
        BoardTask moving = existingTask("todo");
        when(taskMapper.selectById(TASK_ID)).thenReturn(moving);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        // 先查目标列（空），再查原列（含移动任务）
        when(taskMapper.selectList(any())).thenReturn(List.of(), List.of(moving));

        MoveTaskResultVO result = service.move(USER_ID, TASK_ID,
                moveRequest("in_progress", 0, "todo", 1000));

        assertThat(result.isRebalanced()).isFalse();
        assertThat(result.getTask().getStatus()).isEqualTo("in_progress");
        assertThat(result.getTask().getPosition()).isEqualTo(1000);
        assertThat(result.getTask().getCreatedAt()).isNotNull();
        assertThat(result.getTask().getUpdatedAt()).isNotNull();

        // 移动任务只通过 wrapper 更新 status/position/completedAt，不写回可编辑内容字段
        ArgumentCaptor<LambdaUpdateWrapper<BoardTask>> wrapperCaptor = updateWrapperCaptor();
        verify(taskMapper).update(isNull(), wrapperCaptor.capture());
        LambdaUpdateWrapper<BoardTask> wrapper = wrapperCaptor.getValue();
        assertThat(wrapper.getSqlSet())
                .contains("status", "position", "completed_at")
                .doesNotContain("title", "description", "assignee_id");
        assertThat(wrapper.getParamNameValuePairs().values())
                .contains("in_progress", 1000)
                .containsNull();
        verify(taskMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("移动到列末使用最后一个 position + 1000")
    void move_toEndAdds1000() {
        BoardTask moving = existingTask("todo");
        BoardTask last = task(60L, "in_progress", 3000, null);
        when(taskMapper.selectById(TASK_ID)).thenReturn(moving);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        when(taskMapper.selectList(any())).thenReturn(List.of(last), List.of(moving));

        MoveTaskResultVO result = service.move(USER_ID, TASK_ID,
                moveRequest("in_progress", 1, "todo", 1000));

        assertThat(result.isRebalanced()).isFalse();
        assertThat(result.getTask().getPosition()).isEqualTo(4000);
    }

    @Test
    @DisplayName("插入两个任务之间使用中值")
    void move_betweenTwoTasksUsesMidpoint() {
        BoardTask moving = existingTask("todo");
        when(taskMapper.selectById(TASK_ID)).thenReturn(moving);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        when(taskMapper.selectList(any())).thenReturn(
                List.of(task(60L, "in_progress", 1000, null), task(61L, "in_progress", 2000, null)),
                List.of(moving));

        MoveTaskResultVO result = service.move(USER_ID, TASK_ID,
                moveRequest("in_progress", 1, "todo", 1000));

        assertThat(result.isRebalanced()).isFalse();
        assertThat(result.getTask().getPosition()).isEqualTo(1500);
    }

    @Test
    @DisplayName("间隙过小时重排目标列")
    void move_whenGapTooSmallRebalancesColumn() {
        BoardTask moving = existingTask("todo");
        BoardTask prev = task(60L, "in_progress", 1000, null);
        BoardTask next = task(61L, "in_progress", 1001, null);
        when(taskMapper.selectById(TASK_ID)).thenReturn(moving);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        when(taskMapper.selectList(any())).thenReturn(List.of(prev, next), List.of(moving));

        MoveTaskResultVO result = service.move(USER_ID, TASK_ID,
                moveRequest("in_progress", 1, "todo", 1000));

        assertThat(result.isRebalanced()).isTrue();
        assertThat(result.getTask().getPosition()).isEqualTo(2000);

        // 全列都通过 wrapper 更新，任何一行都不能走会覆盖全字段的 updateById
        verify(taskMapper, never()).updateById(any());

        ArgumentCaptor<LambdaUpdateWrapper<BoardTask>> wrapperCaptor = updateWrapperCaptor();
        verify(taskMapper, times(3)).update(isNull(), wrapperCaptor.capture());
        List<LambdaUpdateWrapper<BoardTask>> wrappers = wrapperCaptor.getAllValues();
        assertThat(wrappers)
                .allSatisfy(wrapper -> assertThat(wrapper.getSqlSet()).contains("position"));
        // 兄弟任务只写 position
        assertThat(wrappers.get(0).getParamNameValuePairs().values()).containsExactly(1000);
        assertThat(wrappers.get(1).getParamNameValuePairs().values()).containsExactly(3000);
        // 移动任务只写 status/position/completedAt
        assertThat(wrappers.get(2).getSqlSet())
                .contains("status", "completed_at")
                .doesNotContain("title", "description", "assignee_id");
        assertThat(wrappers.get(2).getParamNameValuePairs().values())
                .contains("in_progress", 2000)
                .containsNull();
    }

    @Test
    @DisplayName("原状态过期返回 8015")
    void move_rejectsStaleOldStatus() {
        BoardTask moving = existingTask("in_progress");
        when(taskMapper.selectById(TASK_ID)).thenReturn(moving);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());

        assertThatThrownBy(() -> service.move(USER_ID, TASK_ID,
                moveRequest("review", 0, "todo", 1000)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8015));
        verify(taskMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("原 position 过期返回 8015")
    void move_rejectsStaleOldPosition() {
        BoardTask moving = existingTask("todo");
        when(taskMapper.selectById(TASK_ID)).thenReturn(moving);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());

        assertThatThrownBy(() -> service.move(USER_ID, TASK_ID,
                moveRequest("in_progress", 0, "todo", 2000)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8015));
        verify(taskMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("移动更新的 WHERE 包含乐观锁 status/position 条件")
    void move_updateWrapperIncludesOptimisticLockConditions() {
        BoardTask moving = existingTask("todo");
        when(taskMapper.selectById(TASK_ID)).thenReturn(moving);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        when(taskMapper.selectList(any())).thenReturn(List.of(), List.of(moving));

        service.move(USER_ID, TASK_ID, moveRequest("in_progress", 0, "todo", 1000));

        ArgumentCaptor<LambdaUpdateWrapper<BoardTask>> wrapperCaptor = updateWrapperCaptor();
        verify(taskMapper).update(isNull(), wrapperCaptor.capture());
        LambdaUpdateWrapper<BoardTask> wrapper = wrapperCaptor.getValue();
        // WHERE 同时锁定读取到的旧 status/position，保证比较与更新原子化
        assertThat(wrapper.getSqlSegment()).contains("status", "position");
        assertThat(wrapper.getParamNameValuePairs().values())
                .contains("todo", 1000, "in_progress");
    }

    @Test
    @DisplayName("移动更新影响 0 行（并发覆盖）时返回 8015")
    void move_zeroAffectedRowsReturns8015() {
        BoardTask moving = existingTask("todo");
        when(taskMapper.selectById(TASK_ID)).thenReturn(moving);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        when(taskMapper.selectList(any())).thenReturn(List.of(), List.of(moving));
        // 模拟另一个请求已先一步改写了 status/position，条件更新不再匹配
        when(taskMapper.update(any(), any())).thenReturn(0);

        assertThatThrownBy(() -> service.move(USER_ID, TASK_ID,
                moveRequest("in_progress", 0, "todo", 1000)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8015));
        verify(activityPublisher, never()).publish(any());
    }

    @Test
    @DisplayName("移入 done 写入 completedAt 并发布 completed 事件")
    void move_intoDoneSetsCompletedAt() {
        BoardTask moving = existingTask("in_progress");
        when(taskMapper.selectById(TASK_ID)).thenReturn(moving);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        when(taskMapper.selectList(any())).thenReturn(List.of(), List.of(moving));

        MoveTaskResultVO result = service.move(USER_ID, TASK_ID,
                moveRequest("done", 0, "in_progress", 1000));

        assertThat(result.getTask().getCompletedAt()).isNotNull();
        ArgumentCaptor<BoardActivityEvent> captor = ArgumentCaptor.forClass(BoardActivityEvent.class);
        verify(activityPublisher).publish(captor.capture());
        BoardActivityEvent event = captor.getValue();
        assertThat(event.getAction()).isEqualTo("completed");
        assertThat(event.getWsType()).isEqualTo("task_moved");
        assertThat(event.getMetadata())
                .containsEntry("oldStatus", "in_progress")
                .containsEntry("newStatus", "done")
                .containsEntry("oldIndex", 0)
                .containsEntry("newIndex", 0)
                .containsEntry("oldPosition", 1000)
                .containsEntry("newPositionValue", 1000);
    }

    @Test
    @DisplayName("移出 done 清空 completedAt 并发布 moved 事件")
    void move_outOfDoneClearsCompletedAt() {
        BoardTask moving = existingTask("done");
        moving.setCompletedAt(java.time.LocalDateTime.now());
        when(taskMapper.selectById(TASK_ID)).thenReturn(moving);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        when(taskMapper.selectList(any())).thenReturn(List.of(), List.of(moving));

        MoveTaskResultVO result = service.move(USER_ID, TASK_ID,
                moveRequest("review", 0, "done", 1000));

        assertThat(result.getTask().getCompletedAt()).isNull();
        ArgumentCaptor<BoardActivityEvent> captor = ArgumentCaptor.forClass(BoardActivityEvent.class);
        verify(activityPublisher).publish(captor.capture());
        assertThat(captor.getValue().getAction()).isEqualTo("moved");
    }

    @Test
    @DisplayName("移动响应填充评论数与子任务数")
    void move_returnsCommentAndSubtaskCounts() {
        BoardTask moving = existingTask("todo");
        when(taskMapper.selectById(TASK_ID)).thenReturn(moving);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        when(taskMapper.selectList(any())).thenReturn(List.of(), List.of(moving));
        when(commentMapper.selectCount(any())).thenReturn(3L);
        when(taskMapper.selectCount(any())).thenReturn(2L);

        MoveTaskResultVO result = service.move(USER_ID, TASK_ID,
                moveRequest("in_progress", 0, "todo", 1000));

        assertThat(result.getTask().getCommentCount()).isEqualTo(3L);
        assertThat(result.getTask().getSubtaskCount()).isEqualTo(2L);
    }

    @Test
    @DisplayName("同列同位置移动为空操作，不更新也不发事件")
    void move_sameStatusSameIndexIsNoOp() {
        BoardTask moving = existingTask("todo");
        when(taskMapper.selectById(TASK_ID)).thenReturn(moving);
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());
        // 目标列排除自身；self 在含自身排序中仍位于索引 0
        when(taskMapper.selectList(any())).thenReturn(List.of(
                task(60L, "todo", 1000, null),
                task(61L, "todo", 2000, null)));

        MoveTaskResultVO result = service.move(USER_ID, TASK_ID,
                moveRequest("todo", 0, "todo", 1000));

        assertThat(result.isRebalanced()).isFalse();
        assertThat(result.getTask().getPosition()).isEqualTo(1000);
        verify(taskMapper, never()).updateById(any());
        verify(activityPublisher, never()).publish(any());
        verify(taskMapper, times(1)).selectList(any());
    }

    // ==================== delete ====================

    @Test
    @DisplayName("删除任务时解绑子任务并删除评论")
    void deleteUnparentsChildrenAndDeletesComments() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(existingTask("todo"));
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());

        service.delete(USER_ID, TASK_ID);

        ArgumentCaptor<LambdaUpdateWrapper<BoardTask>> wrapperCaptor = updateWrapperCaptor();
        verify(taskMapper).update(isNull(), wrapperCaptor.capture());
        LambdaUpdateWrapper<BoardTask> wrapper = wrapperCaptor.getValue();
        assertThat(wrapper.getSqlSet()).contains("parent_task_id");
        // 子任务解绑：SET parent_task_id = NULL
        assertThat(wrapper.getParamNameValuePairs().values()).containsNull();
        verify(commentMapper).delete(any());
        verify(taskMapper).deleteById(TASK_ID);
    }

    @Test
    @DisplayName("删除任务发布 deleted 事件")
    void deletePublishesDeletedEvent() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(existingTask("todo"));
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project());

        service.delete(USER_ID, TASK_ID);

        ArgumentCaptor<BoardActivityEvent> captor = ArgumentCaptor.forClass(BoardActivityEvent.class);
        verify(activityPublisher).publish(captor.capture());
        BoardActivityEvent event = captor.getValue();
        assertThat(event.getAction()).isEqualTo("deleted");
        assertThat(event.getWsType()).isEqualTo("task_deleted");
        assertThat(event.getEntityId()).isEqualTo(TASK_ID);
        assertThat(event.getEntityType()).isEqualTo(BoardActivityPublisher.ENTITY_TYPE_TASK);
        assertThat(event.getActorUserId()).isEqualTo(USER_ID);
        assertThat(event.getTeamId()).isEqualTo(TEAM_ID);
        assertThat(event.getProjectId()).isEqualTo(PROJECT_ID);
        assertThat(event.getPayload()).isInstanceOfSatisfying(Map.class,
                payload -> assertThat(payload).containsEntry("taskId", TASK_ID));
        assertThat(event.getMetadata()).containsEntry("title", "旧标题");
    }

    @Test
    @DisplayName("删除不存在的任务返回 8014")
    void deleteMissingTaskReturns8014() {
        when(taskMapper.selectById(TASK_ID)).thenReturn(null);

        assertThatThrownBy(() -> service.delete(USER_ID, TASK_ID))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(8014));
        verify(commentMapper, never()).delete(any());
        verify(taskMapper, never()).deleteById(any(java.io.Serializable.class));
    }

    private FieldStrategy updateStrategyOf(TableInfo tableInfo, String property) {
        return tableInfo.getFieldList().stream()
                .filter(field -> property.equals(field.getProperty()))
                .map(TableFieldInfo::getUpdateStrategy)
                .findFirst()
                .orElseThrow();
    }

    private CreateBoardTaskRequest createRequest(String status) {
        CreateBoardTaskRequest request = new CreateBoardTaskRequest();
        request.setProjectId(PROJECT_ID);
        request.setTitle("新任务");
        request.setStatus(status);
        return request;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static ArgumentCaptor<LambdaUpdateWrapper<BoardTask>> updateWrapperCaptor() {
        return ArgumentCaptor.forClass((Class) LambdaUpdateWrapper.class);
    }

    private MoveBoardTaskRequest moveRequest(String newStatus, int newPosition,
                                             String oldStatus, int oldPosition) {
        MoveBoardTaskRequest request = new MoveBoardTaskRequest();
        request.setNewStatus(newStatus);
        request.setNewPosition(newPosition);
        request.setOldStatus(oldStatus);
        request.setOldPosition(oldPosition);
        return request;
    }

    private UpdateBoardTaskRequest updateRequest(String status) {
        UpdateBoardTaskRequest request = new UpdateBoardTaskRequest();
        request.setTitle("新标题");
        request.setStatus(status);
        request.setCategory("competitor");
        request.setPriority("high");
        request.setAiAssisted(true);
        return request;
    }

    /**
     * 模拟数据库中已有任务：所有可空字段都有值，用于验证 null 清空。
     */
    private BoardTask existingTask(String status) {
        return BoardTask.builder()
                .id(TASK_ID)
                .teamId(TEAM_ID)
                .projectId(PROJECT_ID)
                .title("旧标题")
                .description("旧描述")
                .status(status)
                .category("research")
                .priority("normal")
                .assigneeId(7L)
                .createdByUserId(USER_ID)
                .dueDate(LocalDate.of(2026, 1, 1))
                .position(1000)
                .aiAssisted(false)
                .parentTaskId(9L)
                .relatedReportId(11L)
                .relatedPersonaId(12L)
                .relatedCompetitorId(13L)
                .createdAt(java.time.LocalDateTime.of(2025, 12, 1, 9, 0))
                .build();
    }

    private Project project() {
        return Project.builder().id(PROJECT_ID).teamId(TEAM_ID).name("测试项目").build();
    }

    private BoardTask task(Long id, String status, int position, Long parentTaskId) {
        return BoardTask.builder()
                .id(id)
                .projectId(PROJECT_ID)
                .teamId(TEAM_ID)
                .status(status)
                .title("任务" + id)
                .position(position)
                .parentTaskId(parentTaskId)
                .build();
    }

    private com.marketai.backend.entity.User user(Long id, String nickname) {
        return com.marketai.backend.entity.User.builder()
                .id(id)
                .nickname(nickname)
                .build();
    }
}
