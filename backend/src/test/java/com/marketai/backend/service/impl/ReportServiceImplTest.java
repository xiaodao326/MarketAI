package com.marketai.backend.service.impl;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableFieldInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.dto.report.CreateReportRequest;
import com.marketai.backend.dto.report.UpdateReportRequest;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.ReportTemplate;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.ReportTemplateMapper;
import com.marketai.backend.security.TeamAccessService;
import com.marketai.backend.security.TeamContextHolder;
import com.marketai.backend.service.report.ReportBlockValidator;
import com.marketai.backend.vo.report.ReportSummaryVO;
import com.marketai.backend.vo.report.ReportVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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

/**
 * 报告服务单元测试。
 * <p>
 * Mapper 与团队权限服务全部 Mock，校验器使用真实实现；不启动 Spring 上下文、不访问数据库。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("报告服务")
class ReportServiceImplTest {

    private static final Long USER_ID = 1L;
    private static final Long TEAM_ID = 10L;
    private static final Long PROJECT_ID = 100L;

    @Mock
    private ReportTemplateMapper templateMapper;

    @Mock
    private ReportMapper reportMapper;

    @Mock
    private TeamAccessService teamAccessService;

    private ReportServiceImpl service;

    @BeforeAll
    static void initTableInfo() {
        // LambdaQueryWrapper.getSqlSegment 需要实体列缓存，这里手动初始化 Report 的 TableInfo
        MybatisConfiguration configuration = new MybatisConfiguration();
        GlobalConfigUtils.setGlobalConfig(configuration,
                new GlobalConfig().setDbConfig(new GlobalConfig.DbConfig()));
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(configuration, ""), Report.class);
    }

    @BeforeEach
    void setUp() {
        ReportBlockValidator validator = new ReportBlockValidator(new ObjectMapper());
        service = new ReportServiceImpl(templateMapper, validator, teamAccessService);
        ReflectionTestUtils.setField(service, "baseMapper", reportMapper);
        TeamContextHolder.set(new TeamContextHolder.TeamContext(USER_ID, TEAM_ID, Role.EDITOR));
    }

    @AfterEach
    void tearDown() {
        TeamContextHolder.clear();
    }

    @Test
    @DisplayName("未传 blocks 时复制模板默认内容块")
    void shouldCreateFromTemplateWhenBlocksOmitted() {
        when(templateMapper.selectOne(any())).thenReturn(templateWithBlocks("full_analysis"));
        when(reportMapper.insert(any(Report.class))).thenReturn(1);

        CreateReportRequest req = new CreateReportRequest();
        req.setProjectId(PROJECT_ID);
        req.setTitle("测试报告");
        req.setTemplateCode("full_analysis");

        ReportVO vo = service.create(USER_ID, req);

        assertThat(vo.getBlocks()).hasSize(1);

        ArgumentCaptor<Report> captor = ArgumentCaptor.forClass(Report.class);
        verify(reportMapper).insert(captor.capture());
        Report saved = captor.getValue();
        assertThat(saved.getVersion()).isEqualTo(1);
        assertThat(saved.getBlocks()).contains("\"cover\"");
        assertThat(saved.getStatus()).isEqualTo("draft");
        assertThat(saved.getSharePermission()).isEqualTo("view");
        assertThat(saved.getCoverConfig()).isEqualTo("{}");
        assertThat(saved.getSettings()).contains("\"showDataSources\":true");
        verify(teamAccessService).requireProject(PROJECT_ID, Role.EDITOR);
    }

    @Test
    @DisplayName("创建报告归属当前团队且创建者保留为 userId")
    void shouldCreateReportInCurrentTeam() {
        when(reportMapper.insert(any(Report.class))).thenReturn(1);

        CreateReportRequest req = new CreateReportRequest();
        req.setProjectId(PROJECT_ID);
        req.setTitle("团队报告");

        ReportVO vo = service.create(USER_ID, req);

        assertThat(vo.getTeamId()).isEqualTo(TEAM_ID);
        assertThat(vo.getUserId()).isEqualTo(USER_ID);

        ArgumentCaptor<Report> captor = ArgumentCaptor.forClass(Report.class);
        verify(reportMapper).insert(captor.capture());
        assertThat(captor.getValue().getTeamId()).isEqualTo(TEAM_ID);
        assertThat(captor.getValue().getUserId()).isEqualTo(USER_ID);
    }

    @Test
    @DisplayName("显式传空 blocks 时不复制模板内容")
    void shouldNotCopyTemplateWhenBlocksExplicitlyEmpty() {
        when(templateMapper.selectOne(any())).thenReturn(templateWithBlocks("full_analysis"));
        when(reportMapper.insert(any(Report.class))).thenReturn(1);

        CreateReportRequest req = new CreateReportRequest();
        req.setProjectId(PROJECT_ID);
        req.setTitle("测试报告");
        req.setTemplateCode("full_analysis");
        req.setBlocks(List.of());

        service.create(USER_ID, req);

        ArgumentCaptor<Report> captor = ArgumentCaptor.forClass(Report.class);
        verify(reportMapper).insert(captor.capture());
        assertThat(captor.getValue().getBlocks()).isEqualTo("[]");
    }

    @Test
    @DisplayName("项目不存在返回 2001")
    void shouldRejectMissingProject() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.PROJECT_NOT_FOUND));

        CreateReportRequest req = new CreateReportRequest();
        req.setProjectId(PROJECT_ID);
        req.setTitle("测试报告");

        assertThatThrownBy(() -> service.create(USER_ID, req))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 2001);

        verify(reportMapper, never()).insert(any());
    }

    @Test
    @DisplayName("项目属于其他团队返回 8002")
    void shouldRejectProjectFromAnotherTeam() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        CreateReportRequest req = new CreateReportRequest();
        req.setProjectId(PROJECT_ID);
        req.setTitle("测试报告");

        assertThatThrownBy(() -> service.create(USER_ID, req))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8002);

        verify(reportMapper, never()).insert(any());
    }

    @Test
    @DisplayName("viewer 创建报告返回 8004")
    void shouldRejectViewerCreate() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN));

        CreateReportRequest req = new CreateReportRequest();
        req.setProjectId(PROJECT_ID);
        req.setTitle("测试报告");

        assertThatThrownBy(() -> service.create(USER_ID, req))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8004);

        verify(reportMapper, never()).insert(any());
    }

    @Test
    @DisplayName("模板不存在返回 7003")
    void shouldRejectUnknownTemplateCode() {
        when(templateMapper.selectOne(any())).thenReturn(null);

        CreateReportRequest req = new CreateReportRequest();
        req.setProjectId(PROJECT_ID);
        req.setTitle("测试报告");
        req.setTemplateCode("ghost_template");

        assertThatThrownBy(() -> service.create(USER_ID, req))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7003);

        verify(reportMapper, never()).insert(any());
    }

    @Test
    @DisplayName("未指定模板且未传 blocks 时保存空内容块")
    void shouldCreateEmptyBlocksWhenNoTemplateAndBlocksNull() {
        when(reportMapper.insert(any(Report.class))).thenReturn(1);

        CreateReportRequest req = new CreateReportRequest();
        req.setProjectId(PROJECT_ID);
        req.setTitle("测试报告");

        service.create(USER_ID, req);

        ArgumentCaptor<Report> captor = ArgumentCaptor.forClass(Report.class);
        verify(reportMapper).insert(captor.capture());
        assertThat(captor.getValue().getBlocks()).isEqualTo("[]");
        assertThat(captor.getValue().getTemplateCode()).isNull();
    }

    @Test
    @DisplayName("更新时清空 templateCode 且版本号自增")
    void shouldIncrementVersionAndClearTemplateCode() {
        Report existing = report(1L, USER_ID, 3);
        existing.setTemplateCode("full_analysis");
        when(teamAccessService.requireReport(1L, Role.EDITOR)).thenReturn(existing);
        when(reportMapper.selectById(1L)).thenReturn(existing);
        when(reportMapper.updateById(any(Report.class))).thenReturn(1);

        UpdateReportRequest req = new UpdateReportRequest();
        req.setTemplateCode("");

        service.update(USER_ID, 1L, req);

        assertThat(existing.getTemplateCode()).isNull();
        assertThat(existing.getVersion()).isEqualTo(4);
    }

    @Test
    @DisplayName("更新时 trim templateCode 与 description")
    void shouldTrimTemplateCodeAndDescriptionOnUpdate() {
        Report existing = report(1L, USER_ID, 1);
        existing.setTemplateCode("old_template");
        existing.setDescription("旧描述");
        when(teamAccessService.requireReport(1L, Role.EDITOR)).thenReturn(existing);
        when(reportMapper.selectById(1L)).thenReturn(existing);
        when(templateMapper.selectOne(any())).thenReturn(templateWithBlocks("full_analysis"));
        when(reportMapper.updateById(any(Report.class))).thenReturn(1);

        UpdateReportRequest req = new UpdateReportRequest();
        req.setTemplateCode("  full_analysis  ");
        req.setDescription("  新描述  ");

        service.update(USER_ID, 1L, req);

        assertThat(existing.getTemplateCode()).isEqualTo("full_analysis");
        assertThat(existing.getDescription()).isEqualTo("新描述");
    }

    @Test
    @DisplayName("更新时 description 空白清空")
    void shouldClearDescriptionWhenBlankOnUpdate() {
        Report existing = report(1L, USER_ID, 1);
        existing.setDescription("旧描述");
        when(teamAccessService.requireReport(1L, Role.EDITOR)).thenReturn(existing);
        when(reportMapper.selectById(1L)).thenReturn(existing);
        when(reportMapper.updateById(any(Report.class))).thenReturn(1);

        UpdateReportRequest req = new UpdateReportRequest();
        req.setDescription("   ");

        service.update(USER_ID, 1L, req);

        assertThat(existing.getDescription()).isNull();
    }

    @Test
    @DisplayName("跨团队更新报告返回 8002")
    void shouldRejectUpdateForAnotherTeam() {
        when(teamAccessService.requireReport(1L, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        UpdateReportRequest req = new UpdateReportRequest();
        req.setTitle("恶意修改");

        assertThatThrownBy(() -> service.update(USER_ID, 1L, req))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8002);

        verify(reportMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("viewer 更新报告返回 8004")
    void shouldRejectViewerUpdate() {
        when(teamAccessService.requireReport(1L, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN));

        UpdateReportRequest req = new UpdateReportRequest();
        req.setTitle("只读用户修改");

        assertThatThrownBy(() -> service.update(USER_ID, 1L, req))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8004);

        verify(reportMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("更新时显式空 blocks 清空内容")
    void shouldClearBlocksWhenExplicitlyEmptyOnUpdate() {
        Report existing = report(1L, USER_ID, 2);
        existing.setBlocks("[{\"id\":\"cover\",\"type\":\"cover\",\"order\":0}]");
        when(teamAccessService.requireReport(1L, Role.EDITOR)).thenReturn(existing);
        when(reportMapper.selectById(1L)).thenReturn(existing);
        when(reportMapper.updateById(any(Report.class))).thenReturn(1);

        UpdateReportRequest req = new UpdateReportRequest();
        req.setBlocks(List.of());

        service.update(USER_ID, 1L, req);

        assertThat(existing.getBlocks()).isEqualTo("[]");
        assertThat(existing.getVersion()).isEqualTo(3);
    }

    @Test
    @DisplayName("更新时标题为空白返回 400")
    void shouldRejectBlankTitleOnUpdate() {
        when(teamAccessService.requireReport(1L, Role.EDITOR)).thenReturn(report(1L, USER_ID, 1));

        UpdateReportRequest req = new UpdateReportRequest();
        req.setTitle("  ");

        assertThatThrownBy(() -> service.update(USER_ID, 1L, req))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 400);

        verify(reportMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("详情不存在返回 7001")
    void shouldRejectMissingReportOnDetail() {
        when(teamAccessService.requireReport(99L, Role.VIEWER))
                .thenThrow(new BusinessException(ResultCode.REPORT_NOT_FOUND));

        assertThatThrownBy(() -> service.getDetail(USER_ID, 99L))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7001);
    }

    @Test
    @DisplayName("跨团队查看报告返回 8002")
    void shouldRejectDetailForAnotherTeam() {
        when(teamAccessService.requireReport(1L, Role.VIEWER))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        assertThatThrownBy(() -> service.getDetail(USER_ID, 1L))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8002);
    }

    @Test
    @DisplayName("详情返回报告所属团队")
    void shouldReturnTeamIdOnDetail() {
        when(teamAccessService.requireReport(1L, Role.VIEWER)).thenReturn(report(1L, USER_ID, 1));

        ReportVO vo = service.getDetail(USER_ID, 1L);

        assertThat(vo.getTeamId()).isEqualTo(TEAM_ID);
    }

    @Test
    @DisplayName("归档不改变版本号")
    void shouldArchiveWithoutChangingVersion() {
        Report existing = report(1L, USER_ID, 3);
        existing.setStatus("draft");
        when(teamAccessService.requireReport(1L, Role.EDITOR)).thenReturn(existing);
        when(reportMapper.updateById(any(Report.class))).thenReturn(1);

        service.archive(USER_ID, 1L);

        assertThat(existing.getStatus()).isEqualTo("archived");
        assertThat(existing.getVersion()).isEqualTo(3);
        verify(reportMapper).updateById(existing);
    }

    @Test
    @DisplayName("归档时清空分享 token、密码并回到 view 权限")
    void shouldClearShareSettingsOnArchive() {
        Report existing = report(1L, USER_ID, 3);
        existing.setStatus("draft");
        existing.setShareToken("share-token");
        existing.setSharePassword("$2a$10$hash");
        existing.setSharePermission("view");
        when(teamAccessService.requireReport(1L, Role.EDITOR)).thenReturn(existing);
        when(reportMapper.updateById(any(Report.class))).thenReturn(1);

        service.archive(USER_ID, 1L);

        assertThat(existing.getShareToken()).isNull();
        assertThat(existing.getSharePassword()).isNull();
        assertThat(existing.getSharePermission()).isEqualTo("view");
    }

    @Test
    @DisplayName("跨团队归档报告返回 8002")
    void shouldRejectArchiveForAnotherTeam() {
        when(teamAccessService.requireReport(1L, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        assertThatThrownBy(() -> service.archive(USER_ID, 1L))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8002);

        verify(reportMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("viewer 归档报告返回 8004")
    void shouldRejectViewerArchive() {
        when(teamAccessService.requireReport(1L, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN));

        assertThatThrownBy(() -> service.archive(USER_ID, 1L))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8004);

        verify(reportMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("归档已归档报告是幂等的")
    void shouldArchiveIdempotently() {
        Report existing = report(1L, USER_ID, 3);
        existing.setStatus("archived");
        when(teamAccessService.requireReport(1L, Role.EDITOR)).thenReturn(existing);

        service.archive(USER_ID, 1L);

        verify(reportMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("列表按当前团队过滤并默认排除已归档报告")
    void shouldFilterByCurrentTeamAndExcludeArchivedByDefault() {
        when(reportMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> inv.getArgument(0));

        service.list(USER_ID, 1, 12, null, null, null, null);

        ArgumentCaptor<LambdaQueryWrapper<Report>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(reportMapper).selectPage(any(Page.class), captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertThat(sql).contains("team_id").contains("status").contains("<>");
    }

    @Test
    @DisplayName("显式状态筛选时精确匹配")
    void shouldFilterByStatusWhenProvided() {
        when(reportMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> inv.getArgument(0));

        service.list(USER_ID, 1, 12, null, "published", null, null);

        ArgumentCaptor<LambdaQueryWrapper<Report>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(reportMapper).selectPage(any(Page.class), captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertThat(sql).contains("status =").doesNotContain("<>");
    }

    @Test
    @DisplayName("列表页大小上限为 100")
    void shouldCapListSizeAt100() {
        when(reportMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> inv.getArgument(0));

        service.list(USER_ID, 1, 500, null, null, null, null);

        ArgumentCaptor<Page> captor = ArgumentCaptor.forClass(Page.class);
        verify(reportMapper).selectPage(captor.capture(), any());
        assertThat(captor.getValue().getSize()).isEqualTo(100L);
    }

    @Test
    @DisplayName("列表结果映射为摘要 VO 并携带 teamId")
    void shouldMapReportPageToSummary() {
        Page<Report> mockPage = new Page<>(1, 12, 1);
        mockPage.setRecords(List.of(report(1L, USER_ID, 2)));
        when(reportMapper.selectPage(any(Page.class), any())).thenReturn(mockPage);

        Page<ReportSummaryVO> result = service.list(USER_ID, 1, 12, null, null, null, null);

        assertThat(result.getTotal()).isEqualTo(1);
        assertThat(result.getRecords()).hasSize(1);
        assertThat(result.getRecords().get(0).getId()).isEqualTo(1L);
        assertThat(result.getRecords().get(0).getTitle()).isEqualTo("报告");
        assertThat(result.getRecords().get(0).getTeamId()).isEqualTo(TEAM_ID);
    }

    @Test
    @DisplayName("可清空字段的更新策略必须为 ALWAYS")
    void shouldMarkClearableFieldsUpdateAlways() {
        // 防止 MyBatis-Plus 默认 NOT_NULL 策略导致 null 清空不落库
        TableInfo tableInfo = TableInfoHelper.getTableInfo(Report.class);
        assertThat(tableInfo).isNotNull();
        assertThat(updateStrategyOf(tableInfo, "description")).isEqualTo(FieldStrategy.ALWAYS);
        assertThat(updateStrategyOf(tableInfo, "templateCode")).isEqualTo(FieldStrategy.ALWAYS);
        // 关闭分享/清除密码依赖 null 能真正落库
        assertThat(updateStrategyOf(tableInfo, "shareToken")).isEqualTo(FieldStrategy.ALWAYS);
        assertThat(updateStrategyOf(tableInfo, "sharePassword")).isEqualTo(FieldStrategy.ALWAYS);
    }

    @Test
    @DisplayName("updatedAt 必须由数据库维护，不参与 UPDATE")
    void shouldMarkUpdatedAtUpdateNever() {
        // JVM 与 MySQL 时区不一致时，Java 写入的墙上时间会偏移；交给数据库 ON UPDATE 维护
        TableInfo tableInfo = TableInfoHelper.getTableInfo(Report.class);
        assertThat(tableInfo).isNotNull();
        assertThat(updateStrategyOf(tableInfo, "updatedAt")).isEqualTo(FieldStrategy.NEVER);
    }

    private FieldStrategy updateStrategyOf(TableInfo tableInfo, String property) {
        return tableInfo.getFieldList().stream()
                .filter(field -> property.equals(field.getProperty()))
                .map(TableFieldInfo::getUpdateStrategy)
                .findFirst()
                .orElseThrow();
    }

    private ReportTemplate templateWithBlocks(String code) {
        return ReportTemplate.builder()
                .code(code)
                .name("模板")
                .defaultBlocks("[{\"id\":\"cover\",\"type\":\"cover\",\"order\":0,\"config\":{},\"data\":{}}]")
                .build();
    }

    private Report report(Long id, Long userId, int version) {
        return Report.builder()
                .id(id)
                .userId(userId)
                .teamId(TEAM_ID)
                .projectId(PROJECT_ID)
                .title("报告")
                .blocks("[]")
                .status("draft")
                .sharePermission("view")
                .version(version)
                .build();
    }
}
