package com.marketai.backend.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.dto.project.AddKeywordsRequest;
import com.marketai.backend.dto.project.CreateProjectRequest;
import com.marketai.backend.dto.project.UpdateProjectRequest;
import com.marketai.backend.entity.CompetitorApp;
import com.marketai.backend.entity.Project;
import com.marketai.backend.mapper.ProjectMapper;
import com.marketai.backend.security.TeamAccessService;
import com.marketai.backend.security.TeamContextHolder;
import com.marketai.backend.service.impl.ProjectServiceImpl;
import com.marketai.backend.vo.project.ProjectVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("ProjectService 单元测试")
class ProjectServiceTest {

    @Mock
    private ProjectMapper projectMapper;

    @Mock
    private TeamAccessService teamAccessService;

    @Mock
    private org.springframework.context.ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private ProjectServiceImpl projectService;

    private static final Long USER_ID = 1L;
    private static final Long TEAM_ID = 10L;
    private static final Long PROJECT_ID = 100L;

    @BeforeAll
    static void initTableInfo() {
        // LambdaQueryWrapper.getSqlSegment 需要实体列缓存，这里手动初始化 Project 的 TableInfo
        MybatisConfiguration configuration = new MybatisConfiguration();
        GlobalConfigUtils.setGlobalConfig(configuration,
                new GlobalConfig().setDbConfig(new GlobalConfig.DbConfig()));
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(configuration, ""), Project.class);
    }

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(projectService, "baseMapper", projectMapper);
        // 默认以团队管理员身份执行, 各用例按需覆盖角色
        TeamContextHolder.set(new TeamContextHolder.TeamContext(USER_ID, TEAM_ID, Role.ADMIN));
    }

    @AfterEach
    void tearDown() {
        TeamContextHolder.clear();
    }

    private Project buildProject(Long id, Long userId, String name, Integer status) {
        return Project.builder()
                .id(id).userId(userId).teamId(TEAM_ID).name(name)
                .description("描述").industry("企业服务").targetMarket("中国")
                .keywords(new ArrayList<>(List.of("AI客服")))
                .competitors(new ArrayList<>(List.of("竞品A")))
                .status(status)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now())
                .build();
    }

    @Nested
    @DisplayName("创建项目")
    class Create {

        @Test
        @DisplayName("正常创建 — 归属当前团队, 状态为草稿(0), 返回完整 ProjectVO")
        void shouldCreateProject() {
            when(projectMapper.insert(any(Project.class))).thenReturn(1);

            CreateProjectRequest req = new CreateProjectRequest();
            req.setName("AI客服市场分析");
            req.setDescription("分析AI客服赛道的市场机会");
            req.setIndustry("企业服务");
            req.setTargetMarket("中国");
            req.setKeywords(List.of("智能客服", "AI客服"));
            req.setCompetitors(List.of("Zendesk"));

            ProjectVO vo = projectService.create(USER_ID, req);

            assertThat(vo.getUserId()).isEqualTo(USER_ID);
            assertThat(vo.getTeamId()).isEqualTo(TEAM_ID);
            assertThat(vo.getName()).isEqualTo("AI客服市场分析");
            assertThat(vo.getStatus()).isEqualTo(0);
            assertThat(vo.getKeywords()).containsExactly("智能客服", "AI客服");

            ArgumentCaptor<Project> captor = ArgumentCaptor.forClass(Project.class);
            verify(projectMapper).insert(captor.capture());
            assertThat(captor.getValue().getTeamId()).isEqualTo(TEAM_ID);
            assertThat(captor.getValue().getUserId()).isEqualTo(USER_ID);
            assertThat(captor.getValue().getStatus()).isEqualTo(0);
            verify(eventPublisher).publishEvent(any(com.marketai.backend.event.ProjectCreatedEvent.class));
        }

        @Test
        @DisplayName("viewer 不能创建项目 — 抛出 TEAM_ROLE_FORBIDDEN(8004)")
        void shouldRejectViewerCreate() {
            TeamContextHolder.set(new TeamContextHolder.TeamContext(USER_ID, TEAM_ID, Role.VIEWER));

            CreateProjectRequest req = new CreateProjectRequest();
            req.setName("越权创建");
            req.setIndustry("企业服务");
            req.setTargetMarket("中国");

            assertThatThrownBy(() -> projectService.create(USER_ID, req))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ResultCode.TEAM_ROLE_FORBIDDEN.getCode());

            verify(projectMapper, never()).insert(any(Project.class));
        }

        @Test
        @DisplayName("keywords 为 null — 存储空列表")
        void shouldHandleNullKeywords() {
            when(projectMapper.insert(any(Project.class))).thenReturn(1);

            CreateProjectRequest req = new CreateProjectRequest();
            req.setName("测试");
            req.setIndustry("电商零售");
            req.setTargetMarket("东南亚");

            ProjectVO vo = projectService.create(USER_ID, req);
            assertThat(vo.getKeywords()).isEmpty();
            assertThat(vo.getCompetitors()).isEmpty();
        }
    }

    @Nested
    @DisplayName("查询项目列表")
    class ListProjects {

        @Test
        @DisplayName("分页查询 — 仅返回当前团队的项目")
        void shouldReturnPagedProjects() {
            Project p1 = buildProject(1L, USER_ID, "项目A", 0);
            Project p2 = buildProject(2L, USER_ID, "项目B", 1);
            Page<Project> mockPage = new Page<>(1, 12);
            mockPage.setRecords(List.of(p1, p2));
            mockPage.setTotal(2);

            when(projectMapper.selectPage(any(Page.class), any(LambdaQueryWrapper.class))).thenReturn(mockPage);

            Page<ProjectVO> result = projectService.listProjects(USER_ID, 1, 12, null, null);

            assertThat(result.getTotal()).isEqualTo(2);
            assertThat(result.getRecords()).hasSize(2);
            assertThat(result.getRecords()).extracting(ProjectVO::getTeamId).containsOnly(TEAM_ID);

            ArgumentCaptor<LambdaQueryWrapper<Project>> wrapperCaptor =
                    ArgumentCaptor.forClass(LambdaQueryWrapper.class);
            verify(projectMapper).selectPage(any(Page.class), wrapperCaptor.capture());
            assertThat(wrapperCaptor.getValue().getSqlSegment()).contains("team_id");
            assertThat(wrapperCaptor.getValue().getParamNameValuePairs().values())
                    .contains(TEAM_ID)
                    .doesNotContain(USER_ID);
        }

        @Test
        @DisplayName("按状态筛选")
        void shouldFilterByStatus() {
            Page<Project> mockPage = new Page<>(1, 12);
            mockPage.setRecords(List.of(buildProject(1L, USER_ID, "活跃项目", 1)));
            mockPage.setTotal(1);

            when(projectMapper.selectPage(any(Page.class), any(LambdaQueryWrapper.class))).thenReturn(mockPage);

            Page<ProjectVO> result = projectService.listProjects(USER_ID, 1, 12, 1, null);
            assertThat(result.getTotal()).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("查询项目详情")
    class GetDetail {

        @Test
        @DisplayName("正常查询 — 团队成员可查看")
        void shouldReturnProjectDetail() {
            Project project = buildProject(PROJECT_ID, USER_ID, "我的项目", 1);
            when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER)).thenReturn(project);

            ProjectVO vo = projectService.getDetail(USER_ID, PROJECT_ID);
            assertThat(vo.getId()).isEqualTo(PROJECT_ID);
            assertThat(vo.getName()).isEqualTo("我的项目");
            assertThat(vo.getTeamId()).isEqualTo(TEAM_ID);
            verify(teamAccessService).requireProject(PROJECT_ID, Role.VIEWER);
        }

        @Test
        @DisplayName("项目不存在 — 抛出 PROJECT_NOT_FOUND(2001)")
        void shouldThrowWhenNotFound() {
            when(teamAccessService.requireProject(999L, Role.VIEWER))
                    .thenThrow(new BusinessException(ResultCode.PROJECT_NOT_FOUND));

            assertThatThrownBy(() -> projectService.getDetail(USER_ID, 999L))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(2001);
        }

        @Test
        @DisplayName("跨团队项目 — 抛出 TEAM_FORBIDDEN(8002)")
        void shouldThrowWhenProjectFromOtherTeam() {
            when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER))
                    .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

            assertThatThrownBy(() -> projectService.getDetail(USER_ID, PROJECT_ID))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(8002);
        }
    }

    @Nested
    @DisplayName("更新项目")
    class Update {

        @Test
        @DisplayName("部分更新 — 只更新传入的字段")
        void shouldPartialUpdate() {
            Project project = buildProject(PROJECT_ID, USER_ID, "旧名称", 1);
            when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project);
            when(projectMapper.updateById(any(Project.class))).thenReturn(1);
            when(projectMapper.selectById(PROJECT_ID)).thenReturn(project);

            UpdateProjectRequest req = new UpdateProjectRequest();
            req.setName("新名称");
            req.setDescription("新描述");

            ProjectVO vo = projectService.update(USER_ID, PROJECT_ID, req);
            assertThat(vo.getName()).isEqualTo("新名称");
            assertThat(vo.getDescription()).isEqualTo("新描述");
            assertThat(vo.getIndustry()).isEqualTo("企业服务"); // 未变更
            verify(teamAccessService).requireProject(PROJECT_ID, Role.EDITOR);
        }

        @Test
        @DisplayName("viewer 不能更新 — 抛出 TEAM_ROLE_FORBIDDEN(8004)")
        void shouldRejectViewerUpdate() {
            when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                    .thenThrow(new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN));

            UpdateProjectRequest req = new UpdateProjectRequest();
            req.setName("恶意修改");

            assertThatThrownBy(() -> projectService.update(USER_ID, PROJECT_ID, req))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(8004);

            verify(projectMapper, never()).updateById(any());
        }

        @Test
        @DisplayName("草稿切换为活跃(0 -> 1) — editor 允许")
        void shouldActivateDraftProject() {
            TeamContextHolder.set(new TeamContextHolder.TeamContext(USER_ID, TEAM_ID, Role.EDITOR));
            Project project = buildProject(PROJECT_ID, USER_ID, "草稿项目", 0);
            when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project);
            when(projectMapper.updateById(any(Project.class))).thenReturn(1);
            when(projectMapper.selectById(PROJECT_ID)).thenReturn(project);

            UpdateProjectRequest req = new UpdateProjectRequest();
            req.setStatus(1);

            ProjectVO vo = projectService.update(USER_ID, PROJECT_ID, req);
            assertThat(vo.getStatus()).isEqualTo(1);
            verify(projectMapper).updateById(project);
        }

        @Test
        @DisplayName("editor 不能通过 update 归档项目(status=2) — 抛出 TEAM_ROLE_FORBIDDEN(8004)")
        void shouldRejectEditorArchiveViaUpdate() {
            TeamContextHolder.set(new TeamContextHolder.TeamContext(USER_ID, TEAM_ID, Role.EDITOR));
            Project project = buildProject(PROJECT_ID, USER_ID, "活跃项目", 1);
            when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project);

            UpdateProjectRequest req = new UpdateProjectRequest();
            req.setStatus(2);

            assertThatThrownBy(() -> projectService.update(USER_ID, PROJECT_ID, req))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(8004);

            verify(projectMapper, never()).updateById(any());
        }

        @Test
        @DisplayName("非法状态码 — 抛出 PARAM_ERROR(400)")
        void shouldRejectInvalidStatus() {
            Project project = buildProject(PROJECT_ID, USER_ID, "草稿项目", 0);
            when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project);

            UpdateProjectRequest req = new UpdateProjectRequest();
            req.setStatus(9);

            assertThatThrownBy(() -> projectService.update(USER_ID, PROJECT_ID, req))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(400);

            verify(projectMapper, never()).updateById(any());
        }
    }

    @Nested
    @DisplayName("软删除(归档)")
    class SoftDelete {

        @Test
        @DisplayName("归档 — status 设为 2")
        void shouldArchiveProject() {
            Project project = buildProject(PROJECT_ID, USER_ID, "待归档", 1);
            when(teamAccessService.requireProject(PROJECT_ID, Role.ADMIN)).thenReturn(project);
            when(projectMapper.updateById(any(Project.class))).thenReturn(1);

            projectService.softDelete(USER_ID, PROJECT_ID);

            assertThat(project.getStatus()).isEqualTo(2);
            verify(projectMapper).updateById(project);
            verify(teamAccessService).requireProject(PROJECT_ID, Role.ADMIN);
        }

        @Test
        @DisplayName("editor 不能归档 — 抛出 TEAM_ROLE_FORBIDDEN(8004)")
        void shouldRejectEditorDelete() {
            when(teamAccessService.requireProject(PROJECT_ID, Role.ADMIN))
                    .thenThrow(new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN));

            assertThatThrownBy(() -> projectService.softDelete(USER_ID, PROJECT_ID))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(8004);

            verify(projectMapper, never()).updateById(any());
        }
    }

    @Nested
    @DisplayName("竞品 App 映射")
    class CompetitorApps {

        @Test
        @DisplayName("创建项目 — 保存并返回 competitorApps")
        void shouldCreateWithCompetitorApps() {
            when(projectMapper.insert(any(Project.class))).thenReturn(1);

            CreateProjectRequest req = new CreateProjectRequest();
            req.setName("竞品分析");
            req.setIndustry("企业服务");
            req.setTargetMarket("中国");
            req.setCompetitorApps(List.of(
                    new CompetitorApp("微信", "414478124"),
                    new CompetitorApp("钉钉", "930531148")
            ));

            ProjectVO vo = projectService.create(USER_ID, req);

            assertThat(vo.getCompetitorApps()).containsExactly(
                    new CompetitorApp("微信", "414478124"),
                    new CompetitorApp("钉钉", "930531148")
            );

            ArgumentCaptor<Project> captor = ArgumentCaptor.forClass(Project.class);
            verify(projectMapper).insert(captor.capture());
            assertThat(captor.getValue().getCompetitorApps()).hasSize(2);
        }

        @Test
        @DisplayName("查询项目详情 — 返回 competitorApps")
        void shouldReturnCompetitorAppsInDetail() {
            Project project = buildProject(PROJECT_ID, USER_ID, "项目", 1);
            project.setCompetitorApps(List.of(new CompetitorApp("微信", "414478124")));
            when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER)).thenReturn(project);

            ProjectVO vo = projectService.getDetail(USER_ID, PROJECT_ID);
            assertThat(vo.getCompetitorApps())
                    .containsExactly(new CompetitorApp("微信", "414478124"));
        }

        @Test
        @DisplayName("更新项目 — 只修改 competitorApps")
        void shouldUpdateOnlyCompetitorApps() {
            Project project = buildProject(PROJECT_ID, USER_ID, "原名称", 1);
            when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project);
            when(projectMapper.updateById(any(Project.class))).thenReturn(1);
            when(projectMapper.selectById(PROJECT_ID)).thenReturn(project);

            UpdateProjectRequest req = new UpdateProjectRequest();
            req.setCompetitorApps(List.of(new CompetitorApp("小红书", "741292507")));

            ProjectVO vo = projectService.update(USER_ID, PROJECT_ID, req);

            assertThat(vo.getCompetitorApps())
                    .containsExactly(new CompetitorApp("小红书", "741292507"));
            assertThat(vo.getName()).isEqualTo("原名称");
        }

        @Test
        @DisplayName("空列表 — 合法")
        void shouldAcceptEmptyList() {
            when(projectMapper.insert(any(Project.class))).thenReturn(1);

            CreateProjectRequest req = new CreateProjectRequest();
            req.setName("空竞品");
            req.setIndustry("企业服务");
            req.setTargetMarket("中国");
            req.setCompetitorApps(List.of());

            ProjectVO vo = projectService.create(USER_ID, req);
            assertThat(vo.getCompetitorApps()).isEmpty();
        }

        @Test
        @DisplayName("按 appId 去重 — 保留第一个")
        void shouldDeduplicateByAppId() {
            when(projectMapper.insert(any(Project.class))).thenReturn(1);

            CreateProjectRequest req = new CreateProjectRequest();
            req.setName("重复竞品");
            req.setIndustry("企业服务");
            req.setTargetMarket("中国");
            req.setCompetitorApps(List.of(
                    new CompetitorApp("微信", "414478124"),
                    new CompetitorApp("微信重复", "414478124")
            ));

            ProjectVO vo = projectService.create(USER_ID, req);
            assertThat(vo.getCompetitorApps())
                    .containsExactly(new CompetitorApp("微信", "414478124"));
        }

        @Test
        @DisplayName("按 name 去重 — 同名 app 会冲突，保留第一个")
        void shouldDeduplicateByName() {
            when(projectMapper.insert(any(Project.class))).thenReturn(1);

            CreateProjectRequest req = new CreateProjectRequest();
            req.setName("同名竞品");
            req.setIndustry("企业服务");
            req.setTargetMarket("中国");
            req.setCompetitorApps(List.of(
                    new CompetitorApp("微信", "414478124"),
                    new CompetitorApp("微信", "930531148")
            ));

            ProjectVO vo = projectService.create(USER_ID, req);
            assertThat(vo.getCompetitorApps())
                    .containsExactly(new CompetitorApp("微信", "414478124"));
        }

        @Test
        @DisplayName("被丢弃的重复项不应污染 seen 集合导致后续唯一项丢失")
        void shouldNotLoseLaterUniqueAppAfterDroppedDuplicate() {
            when(projectMapper.insert(any(Project.class))).thenReturn(1);

            CreateProjectRequest req = new CreateProjectRequest();
            req.setName("交叉重复竞品");
            req.setIndustry("企业服务");
            req.setTargetMarket("中国");
            req.setCompetitorApps(List.of(
                    new CompetitorApp("A", "111111"),
                    new CompetitorApp("A", "222222"),
                    new CompetitorApp("B", "222222")
            ));

            ProjectVO vo = projectService.create(USER_ID, req);

            assertThat(vo.getCompetitorApps()).containsExactly(
                    new CompetitorApp("A", "111111"),
                    new CompetitorApp("B", "222222"));
        }

        @Test
        @DisplayName("非法 appId — 抛出 PARAM_ERROR(400)")
        void shouldRejectInvalidAppId() {
            CreateProjectRequest nonNumeric = new CreateProjectRequest();
            nonNumeric.setName("非法竞品");
            nonNumeric.setIndustry("企业服务");
            nonNumeric.setTargetMarket("中国");
            nonNumeric.setCompetitorApps(List.of(new CompetitorApp("微信", "abc123")));

            assertThatThrownBy(() -> projectService.create(USER_ID, nonNumeric))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(400);

            CreateProjectRequest tooLong = new CreateProjectRequest();
            tooLong.setName("非法竞品");
            tooLong.setIndustry("企业服务");
            tooLong.setTargetMarket("中国");
            tooLong.setCompetitorApps(List.of(new CompetitorApp("微信", "1234567890123")));

            assertThatThrownBy(() -> projectService.create(USER_ID, tooLong))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(400);

            verify(projectMapper, never()).insert(any(Project.class));
        }

        @Test
        @DisplayName("超过 20 个竞品 — 抛出 PARAM_ERROR(400)")
        void shouldRejectMoreThanTwenty() {
            CreateProjectRequest req = new CreateProjectRequest();
            req.setName("超量竞品");
            req.setIndustry("企业服务");
            req.setTargetMarket("中国");
            List<CompetitorApp> apps = new ArrayList<>();
            for (int i = 0; i < 21; i++) {
                apps.add(new CompetitorApp("竞品" + i, "100000" + i));
            }
            req.setCompetitorApps(apps);

            assertThatThrownBy(() -> projectService.create(USER_ID, req))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(400);

            verify(projectMapper, never()).insert(any(Project.class));
        }
    }

    @Nested
    @DisplayName("关键词管理")
    class Keywords {

        @Test
        @DisplayName("追加关键词 — 去重后追加")
        void shouldAddKeywords() {
            Project project = buildProject(PROJECT_ID, USER_ID, "项目", 1);
            project.setKeywords(new ArrayList<>(List.of("AI客服", "智能客服")));
            when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project);
            when(projectMapper.updateById(any(Project.class))).thenReturn(1);
            when(projectMapper.selectById(PROJECT_ID)).thenReturn(project);

            AddKeywordsRequest req = new AddKeywordsRequest();
            req.setKeywords(List.of("AI客服", "大模型", "NLP")); // "AI客服" 已存在, 应去重

            ProjectVO vo = projectService.addKeywords(USER_ID, PROJECT_ID, req);
            assertThat(vo.getKeywords()).containsExactlyInAnyOrder("AI客服", "智能客服", "大模型", "NLP");
        }

        @Test
        @DisplayName("超限 — keyword 总数超过 20 抛出 KEYWORD_LIMIT(2003)")
        void shouldThrowWhenExceedsLimit() {
            Project project = buildProject(PROJECT_ID, USER_ID, "项目", 1);
            List<String> almostFull = new ArrayList<>();
            for (int i = 0; i < 18; i++) almostFull.add("keyword_" + i);
            project.setKeywords(almostFull);
            when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project);

            AddKeywordsRequest req = new AddKeywordsRequest();
            req.setKeywords(List.of("new1", "new2", "new3")); // 18 + 3 = 21 > 20

            assertThatThrownBy(() -> projectService.addKeywords(USER_ID, PROJECT_ID, req))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(2003);

            verify(projectMapper, never()).updateById(any());
        }

        @Test
        @DisplayName("移除关键词")
        void shouldRemoveKeyword() {
            Project project = buildProject(PROJECT_ID, USER_ID, "项目", 1);
            project.setKeywords(new ArrayList<>(List.of("AI客服", "智能客服", "大模型")));
            when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR)).thenReturn(project);
            when(projectMapper.updateById(any(Project.class))).thenReturn(1);
            when(projectMapper.selectById(PROJECT_ID)).thenReturn(project);

            ProjectVO vo = projectService.removeKeyword(USER_ID, PROJECT_ID, "智能客服");
            assertThat(vo.getKeywords()).containsExactly("AI客服", "大模型");
        }
    }
}
