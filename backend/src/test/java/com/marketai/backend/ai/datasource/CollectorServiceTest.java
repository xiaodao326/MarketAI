package com.marketai.backend.ai.datasource;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.marketai.backend.ai.datasource.dto.ProjectFetchResult;
import com.marketai.backend.ai.datasource.dto.ResolvedSource;
import com.marketai.backend.ai.datasource.dto.SyncProgressMessage;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.health.HealthChecker;
import com.marketai.backend.ai.datasource.registry.DataSourceConfig;
import com.marketai.backend.ai.datasource.registry.DataSourceRegistry;
import com.marketai.backend.ai.datasource.ws.SyncProgressWebSocketHandler;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.entity.Project;
import com.marketai.backend.entity.Team;
import com.marketai.backend.mapper.DataSourceMapper;
import com.marketai.backend.mapper.ProjectMapper;
import com.marketai.backend.mapper.TeamMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Semaphore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("采集主流程单元测试")
@ExtendWith(MockitoExtension.class)
class CollectorServiceTest {

    private static final String CODE = "weibo";

    @Mock
    private DataSourceManagementService managementService;

    @Mock
    private DataSourceRegistry registry;

    @Mock
    private DataSourceMapper dataSourceMapper;

    @Mock
    private ProjectMapper projectMapper;

    @Mock
    private TeamMapper teamMapper;

    @Mock
    private CollectorQueue collectorQueue;

    @Mock
    private SyncLogger syncLogger;

    @Mock
    private HealthChecker healthChecker;

    @Mock
    private SyncProgressWebSocketHandler progressHandler;

    private DataSourceConnector connector;
    private CollectorService service;
    private SyncLogger.SyncContext ctx;
    private DataSourceInfo source;

    @BeforeAll
    static void initTableInfo() {
        // LambdaQueryWrapper.getSqlSegment 需要 Project 列缓存
        MybatisConfiguration configuration = new MybatisConfiguration();
        GlobalConfigUtils.setGlobalConfig(configuration,
                new GlobalConfig().setDbConfig(new GlobalConfig.DbConfig()));
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(configuration, ""), Project.class);
    }

    @BeforeEach
    void setUp() {
        DataSourceConfig config = new DataSourceConfig();
        config.setSyncSemaphorePermits(5);
        connector = mock(DataSourceConnector.class);
        service = new CollectorService(managementService, registry, dataSourceMapper, projectMapper,
                teamMapper, collectorQueue, syncLogger, healthChecker, progressHandler, config);
        // 测试中关闭重试退避等待，避免真实睡眠
        ReflectionTestUtils.setField(service, "retryBackoffMs", 0L);

        source = DataSourceInfo.builder().id(1L).code(CODE).enabled(true).build();
        ctx = new SyncLogger.SyncContext(1L, null, "manual", LocalDateTime.now());
    }

    @Test
    @DisplayName("采集范围包含草稿项目，只排除已归档项目")
    void shouldSelectDraftAndActiveProjectsForCollection() {
        when(managementService.requireSource(CODE)).thenReturn(source);
        when(registry.getConnector(CODE)).thenReturn(Optional.of(connector));
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        when(projectMapper.selectList(any())).thenReturn(List.of());

        service.collectSourceForAllProjects(CODE, "manual");

        ArgumentCaptor<LambdaQueryWrapper<Project>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(projectMapper).selectList(captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertThat(sql).containsIgnoringCase("status").containsIgnoringCase("in");
        assertThat(captor.getValue().getParamNameValuePairs().values()).contains(0, 1);
    }

    @Test
    void shouldCallFetchForProjectOncePerProjectNotPerKeyword() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project project = project(100L, 1L, "AI客服", "价格监控");
        stubCommon(project);
        when(managementService.resolve(CODE, 1L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(connector.fetchForProjectResult(eq(project), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenReturn(result(point("AI客服"), point("价格监控")));

        service.collectSourceForAllProjects(CODE, "manual");

        // 项目级连接器每个项目只调用一次，不再按关键词逐个调用
        verify(connector, times(1)).fetchForProjectResult(eq(project), any(LocalDate.class),
                any(LocalDate.class), anyMap());
        verify(connector, never()).fetch(anyString(), any(LocalDate.class), any(LocalDate.class), anyMap());
        verify(collectorQueue, times(2)).enqueue(any(TrendDataPoint.class));
    }

    @Test
    void shouldSkipNullOrBlankKeywordsInDefaultFetchForProject() {
        DataSourceConnector defaultConnector = mock(DataSourceConnector.class, CALLS_REAL_METHODS);
        when(defaultConnector.fetch(anyString(), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenAnswer(invocation -> List.of(point(invocation.getArgument(0))));
        Project project = project(100L, 1L, null, " ", "AI客服");

        List<TrendDataPoint> points = defaultConnector.fetchForProject(project,
                LocalDate.now().minusDays(6), LocalDate.now(), Map.of());

        // null/空白关键词被跳过，连接器只收到有效关键词且不会 NPE
        assertThat(points).extracting(TrendDataPoint::getKeyword).containsExactly("AI客服");
        verify(defaultConnector, times(1)).fetch(anyString(), any(LocalDate.class),
                any(LocalDate.class), anyMap());
        verify(defaultConnector).fetch(eq("AI客服"), any(LocalDate.class), any(LocalDate.class), anyMap());
    }

    @Test
    void shouldPassResolvedConfigToConnector() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project project = project(100L, 1L, "AI客服");
        stubCommon(project);
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("base_url", "custom");
        when(managementService.resolve(CODE, 1L))
                .thenReturn(Optional.of(resolved(connector, true, config)));
        TrendDataPoint point = point("AI客服");
        when(connector.fetchForProjectResult(eq(project), any(LocalDate.class), any(LocalDate.class), eq(config)))
                .thenReturn(result(point));

        service.collectSourceForAllProjects(CODE, "manual");

        ArgumentCaptor<TrendDataPoint> captor = ArgumentCaptor.forClass(TrendDataPoint.class);
        verify(collectorQueue).enqueue(captor.capture());
        TrendDataPoint queued = captor.getValue();
        assertThat(queued.getProjectId()).isEqualTo(100L);
        assertThat(queued.getSourceId()).isEqualTo(1L);
        assertThat(queued.getConfidence()).isEqualByComparingTo("1.00");
        verify(syncLogger).finish(ctx, 1, "success", null);
        verify(healthChecker).recordSuccess(1L);
    }

    @Test
    void shouldSkipWhenUserDisabledSource() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project project = project(100L, 1L, "AI客服");
        stubCommon(project);
        when(managementService.resolve(CODE, 1L))
                .thenReturn(Optional.of(resolved(connector, false, Map.of())));

        service.collectSourceForAllProjects(CODE, "manual");

        verify(connector, never()).fetchForProjectResult(any(Project.class), any(LocalDate.class),
                any(LocalDate.class), anyMap());
        verify(syncLogger).finish(ctx, 0, "success", null);
    }

    @Test
    void shouldExcludeSkippedProjectsFromTotal() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project enabled = project(100L, 1L, "AI客服");
        Project disabled = project(200L, 2L, "价格监控");
        when(managementService.requireSource(CODE)).thenReturn(source);
        when(registry.getConnector(CODE)).thenReturn(Optional.of(connector));
        when(projectMapper.selectList(any())).thenReturn(List.of(enabled, disabled));
        when(managementService.resolve(CODE, 1L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(managementService.resolve(CODE, 2L))
                .thenReturn(Optional.of(resolved(connector, false, Map.of())));
        when(connector.fetchForProjectResult(eq(enabled), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenReturn(result(point("AI客服")));

        service.collectSourceForAllProjects(CODE, "manual");

        // 禁用项目既不计入 total，也不会触发连接器
        ArgumentCaptor<SyncProgressMessage> captor = ArgumentCaptor.forClass(SyncProgressMessage.class);
        verify(progressHandler, times(2)).broadcast(captor.capture());
        SyncProgressMessage started = captor.getAllValues().stream()
                .filter(message -> "sync_started".equals(message.getType()))
                .findFirst()
                .orElseThrow();
        assertThat(started.getTotal()).isEqualTo(1);
        verify(connector, never()).fetchForProjectResult(eq(disabled), any(LocalDate.class),
                any(LocalDate.class), anyMap());
    }

    @Test
    void shouldRecordPartialWhenSomeProjectsFail() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project failing = project(100L, 1L, "AI客服");
        Project healthy = project(200L, 2L, "价格监控");
        when(managementService.requireSource(CODE)).thenReturn(source);
        when(registry.getConnector(CODE)).thenReturn(Optional.of(connector));
        when(projectMapper.selectList(any())).thenReturn(List.of(failing, healthy));
        when(managementService.resolve(CODE, 1L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(managementService.resolve(CODE, 2L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(connector.fetchForProjectResult(eq(failing), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenThrow(new RuntimeException("接口超时"));
        when(connector.fetchForProjectResult(eq(healthy), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenReturn(result(point("价格监控")));

        service.collectSourceForAllProjects(CODE, "manual");

        // 失败项目重试 3 次，成功项目只调用 1 次
        verify(connector, times(3)).fetchForProjectResult(eq(failing), any(LocalDate.class),
                any(LocalDate.class), anyMap());
        verify(connector, times(1)).fetchForProjectResult(eq(healthy), any(LocalDate.class),
                any(LocalDate.class), anyMap());
        verify(syncLogger).finish(eq(ctx), eq(1), eq("partial"), contains("项目 100"));
        // partial 不重置健康计数
        verify(healthChecker).recordFailure(1L);
        verify(healthChecker, never()).recordSuccess(anyLong());
    }

    @Test
    void shouldMarkFailedWhenAllProjectsFail() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project project = project(100L, 1L, "AI客服");
        stubCommon(project);
        when(managementService.resolve(CODE, 1L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(connector.fetchForProjectResult(any(Project.class), any(LocalDate.class),
                any(LocalDate.class), anyMap()))
                .thenThrow(new RuntimeException("数据源不可用"));

        service.collectSourceForAllProjects(CODE, "manual");

        verify(connector, times(3)).fetchForProjectResult(any(Project.class), any(LocalDate.class),
                any(LocalDate.class), anyMap());
        verify(syncLogger).finish(eq(ctx), eq(0), eq("failed"), contains("项目 100"));
        verify(healthChecker).recordFailure(1L);
        verify(healthChecker, never()).recordSuccess(anyLong());
    }

    @Test
    void shouldMarkFailedWhenConnectorMissing() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        when(managementService.requireSource(CODE)).thenReturn(source);
        when(registry.getConnector(CODE)).thenReturn(Optional.empty());

        service.collectSourceForAllProjects(CODE, "manual");

        verify(syncLogger).finish(eq(ctx), eq(0), eq("failed"), contains("连接器"));
        verify(healthChecker).recordFailure(1L);
        verify(projectMapper, never()).selectList(any());
    }

    @Test
    void shouldUpdateLastSyncWhenConnectorMissingToAvoidRetrigger() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        when(managementService.requireSource(CODE)).thenReturn(source);
        when(registry.getConnector(CODE)).thenReturn(Optional.empty());

        service.collectSourceForAllProjects(CODE, "manual");

        // 无连接器也要推进 last_sync_at，否则 60 秒调度会反复触发同一失败
        ArgumentCaptor<DataSourceInfo> captor = ArgumentCaptor.forClass(DataSourceInfo.class);
        verify(dataSourceMapper).updateById(captor.capture());
        assertThat(captor.getValue().getId()).isEqualTo(1L);
        assertThat(captor.getValue().getLastSyncAt()).isNotNull();
    }

    @Test
    void shouldSendProjectProgressToProjectOwnerOnly() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project project = project(100L, 7L, "AI客服");
        stubCommon(project);
        when(managementService.resolve(CODE, 7L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(connector.fetchForProjectResult(eq(project), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenReturn(result(point("AI客服")));

        service.collectSourceForAllProjects(CODE, "manual");

        ArgumentCaptor<SyncProgressMessage> captor = ArgumentCaptor.forClass(SyncProgressMessage.class);
        verify(progressHandler).broadcastToUser(eq(7L), captor.capture());
        SyncProgressMessage progress = captor.getValue();
        assertThat(progress.getKeyword()).isNull();
        assertThat(progress.getProjectId()).isEqualTo(100L);
        assertThat(progress.getProcessed()).isEqualTo(1);
        assertThat(progress.getTotal()).isEqualTo(1);
        // 源级开始/完成事件走聚合广播，不含 keyword/projectId
        verify(progressHandler, times(2)).broadcast(any(SyncProgressMessage.class));
    }

    @Test
    void shouldResolveConfigWithTeamOwnerInsteadOfCreator() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project project = teamProject(100L, 1L, 5L, "AI客服");
        stubCommonForTeam(project, 5L, 90L);
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("base_url", "team-owner");
        when(managementService.resolve(CODE, 90L))
                .thenReturn(Optional.of(resolved(connector, true, config)));
        when(connector.fetchForProjectResult(eq(project), any(LocalDate.class), any(LocalDate.class), eq(config)))
                .thenReturn(result(point("AI客服")));

        service.collectSourceForAllProjects(CODE, "manual");

        // 采集配置按团队 owner 解析, 不使用项目创建者
        verify(managementService).resolve(CODE, 90L);
        verify(managementService, never()).resolve(CODE, 1L);
        verify(connector).fetchForProjectResult(eq(project), any(LocalDate.class),
                any(LocalDate.class), eq(config));
        verify(collectorQueue).enqueue(any(TrendDataPoint.class));
    }

    @Test
    void shouldStillCollectWhenCreatorHasBeenRemovedFromTeam() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        // 创建者 1 已不在团队中, 团队 owner 为 90
        Project project = teamProject(100L, 1L, 5L, "AI客服");
        stubCommonForTeam(project, 5L, 90L);
        when(managementService.resolve(CODE, 90L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(connector.fetchForProjectResult(eq(project), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenReturn(result(point("AI客服")));

        service.collectSourceForAllProjects(CODE, "manual");

        verify(collectorQueue).enqueue(any(TrendDataPoint.class));
        verify(syncLogger).finish(ctx, 1, "success", null);
    }

    @Test
    void shouldSendTeamProgressWithTeamIdToTeamMembers() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project project = teamProject(100L, 1L, 5L, "AI客服");
        stubCommonForTeam(project, 5L, 90L);
        when(managementService.resolve(CODE, 90L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(connector.fetchForProjectResult(eq(project), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenReturn(result(point("AI客服")));

        service.collectSourceForAllProjects(CODE, "manual");

        ArgumentCaptor<SyncProgressMessage> captor = ArgumentCaptor.forClass(SyncProgressMessage.class);
        verify(progressHandler).broadcastToTeam(eq(5L), captor.capture());
        SyncProgressMessage progress = captor.getValue();
        assertThat(progress.getTeamId()).isEqualTo(5L);
        assertThat(progress.getProjectId()).isEqualTo(100L);
        verify(progressHandler, never()).broadcastToUser(any(), any());
    }

    @Test
    void shouldNotLeakKeywordOrProjectIdInAggregateBroadcast() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project project = project(100L, 7L, "AI客服");
        stubCommon(project);
        when(managementService.resolve(CODE, 7L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        // 异常文本刻意嵌入关键词与项目ID, 聚合广播不得原样带出
        when(connector.fetchForProjectResult(any(Project.class), any(LocalDate.class),
                any(LocalDate.class), anyMap()))
                .thenThrow(new RuntimeException("接口超时: keyword=AI客服, projectId=100"));

        service.collectSourceForAllProjects(CODE, "manual");

        ArgumentCaptor<SyncProgressMessage> captor = ArgumentCaptor.forClass(SyncProgressMessage.class);
        verify(progressHandler, times(2)).broadcast(captor.capture());
        for (SyncProgressMessage message : captor.getAllValues()) {
            assertThat(message.getKeyword()).isNull();
            assertThat(message.getProjectId()).isNull();
            if (message.getMessage() != null) {
                assertThat(message.getMessage()).doesNotContain("AI客服", "100");
            }
        }
        // 同步日志仍保留明细供管理员排查
        verify(syncLogger).finish(eq(ctx), eq(0), eq("failed"), contains("AI客服"));
    }

    @Test
    void shouldSendProjectLevelEventsToOwnerAndSkipGlobalHealth() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project project = project(100L, 7L, "AI客服");
        when(projectMapper.selectById(100L)).thenReturn(project);
        when(managementService.resolve(CODE, 7L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(connector.fetchForProjectResult(eq(project), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenReturn(result(point("AI客服")));

        service.collectFromSource(CODE, 100L, "manual");

        // 开始、项目进度、完成三条项目级事件都只发给项目所有者
        verify(progressHandler, times(3)).broadcastToUser(eq(7L), any(SyncProgressMessage.class));
        verify(progressHandler, never()).broadcast(any(SyncProgressMessage.class));
        // 项目级采集不改全局健康状态，只有源级采集才更新
        verify(healthChecker, never()).recordSuccess(anyLong());
        verify(healthChecker, never()).recordFailure(anyLong());
    }

    @Test
    void shouldNotUpdateGlobalHealthOnProjectLevelFailure() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project project = project(100L, 7L, "AI客服");
        when(projectMapper.selectById(100L)).thenReturn(project);
        when(managementService.resolve(CODE, 7L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(connector.fetchForProjectResult(any(Project.class), any(LocalDate.class),
                any(LocalDate.class), anyMap()))
                .thenThrow(new RuntimeException("数据源不可用"));

        service.collectFromSource(CODE, 100L, "manual");

        verify(syncLogger).finish(eq(ctx), eq(0), eq("failed"), contains("项目 100"));
        verify(healthChecker, never()).recordFailure(anyLong());
        verify(healthChecker, never()).recordSuccess(anyLong());
    }

    @Test
    void shouldNotLeakSemaphoreWhenSyncLoggerStartFails() {
        Project project = project(100L, 1L, "AI客服");
        stubCommon(project);
        when(managementService.resolve(CODE, 1L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(connector.fetchForProjectResult(eq(project), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenReturn(result(point("AI客服")));
        // 第一次 start 抛异常，第二次恢复正常
        when(syncLogger.start(any(), any(), any()))
                .thenThrow(new RuntimeException("数据库不可用"))
                .thenReturn(ctx);

        assertThatThrownBy(() -> service.collectSourceForAllProjects(CODE, "manual"))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("数据库不可用");

        // 第一次失败未获取许可，5 个许可应全部可用
        Semaphore semaphore = (Semaphore) ReflectionTestUtils.getField(service, "syncSemaphore");
        assertThat(semaphore).isNotNull();
        assertThat(semaphore.availablePermits()).isEqualTo(5);

        // 第二次调用仍能正常采集并入队
        service.collectSourceForAllProjects(CODE, "manual");

        verify(collectorQueue).enqueue(any(TrendDataPoint.class));
        verify(syncLogger).finish(ctx, 1, "success", null);
    }

    @Test
    void shouldMarkPartialAndRecordFailureWhenSomeUnitsDegraded() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project degraded = project(100L, 1L, "AI客服");
        Project healthy = project(200L, 2L, "价格监控");
        when(managementService.requireSource(CODE)).thenReturn(source);
        when(registry.getConnector(CODE)).thenReturn(Optional.of(connector));
        when(projectMapper.selectList(any())).thenReturn(List.of(degraded, healthy));
        when(managementService.resolve(CODE, 1L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(managementService.resolve(CODE, 2L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(connector.fetchForProjectResult(eq(degraded), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenReturn(new ProjectFetchResult(List.of(point("AI客服")), 1, "robots/403"));
        when(connector.fetchForProjectResult(eq(healthy), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenReturn(result(point("价格监控")));

        service.collectSourceForAllProjects(CODE, "manual");

        // 降级结果不重试，只调用一次
        verify(connector, times(1)).fetchForProjectResult(eq(degraded), any(LocalDate.class),
                any(LocalDate.class), anyMap());
        verify(syncLogger).finish(eq(ctx), eq(2), eq("partial"), contains("robots/403"));
        // partial 不能当作健康成功
        verify(healthChecker).recordFailure(1L);
        verify(healthChecker, never()).recordSuccess(anyLong());
    }

    @Test
    void shouldMarkFailedWhenAllUnitsDegradedWithoutPoints() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project project = project(100L, 1L, "AI客服");
        stubCommon(project);
        when(managementService.resolve(CODE, 1L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(connector.fetchForProjectResult(any(Project.class), any(LocalDate.class),
                any(LocalDate.class), anyMap()))
                .thenReturn(new ProjectFetchResult(List.of(), 1, "robots/403"));

        service.collectSourceForAllProjects(CODE, "manual");

        verify(syncLogger).finish(eq(ctx), eq(0), eq("failed"), contains("robots/403"));
        verify(healthChecker).recordFailure(1L);
        verify(healthChecker, never()).recordSuccess(anyLong());
    }

    @Test
    void shouldCountResolveFailureInTotalAndMarkFailed() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project project = project(100L, 1L, "AI客服");
        stubCommon(project);
        when(managementService.resolve(CODE, 1L))
                .thenThrow(new RuntimeException("配置解密失败"));

        service.collectSourceForAllProjects(CODE, "manual");

        // 解析失败的项目计入 total 与失败数，而不是被静默跳过
        ArgumentCaptor<SyncProgressMessage> captor = ArgumentCaptor.forClass(SyncProgressMessage.class);
        verify(progressHandler, times(2)).broadcast(captor.capture());
        SyncProgressMessage started = captor.getAllValues().stream()
                .filter(message -> "sync_started".equals(message.getType()))
                .findFirst()
                .orElseThrow();
        assertThat(started.getTotal()).isEqualTo(1);
        verify(connector, never()).fetchForProjectResult(any(Project.class), any(LocalDate.class),
                any(LocalDate.class), anyMap());
        verify(syncLogger).finish(eq(ctx), eq(0), eq("failed"), contains("配置解析失败"));
        verify(healthChecker).recordFailure(1L);
    }

    @Test
    void shouldTreatEmptyResultWithoutDegradationAsSuccess() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project project = project(100L, 1L, "AI客服");
        stubCommon(project);
        when(managementService.resolve(CODE, 1L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(connector.fetchForProjectResult(any(Project.class), any(LocalDate.class),
                any(LocalDate.class), anyMap()))
                .thenReturn(new ProjectFetchResult(List.of(), 0, null));

        service.collectSourceForAllProjects(CODE, "manual");

        // 合法的无数据结果（如自定义上传源）仍然是 success
        verify(syncLogger).finish(ctx, 0, "success", null);
        verify(healthChecker).recordSuccess(1L);
    }

    private ProjectFetchResult result(TrendDataPoint... points) {
        return new ProjectFetchResult(List.of(points), 0, null);
    }

    private Project project(Long id, Long userId, String... keywords) {
        return Project.builder()
                .id(id)
                .userId(userId)
                .keywords(Arrays.asList(keywords))
                .status(1)
                .build();
    }

    private Project teamProject(Long id, Long userId, Long teamId, String... keywords) {
        return Project.builder()
                .id(id)
                .userId(userId)
                .teamId(teamId)
                .keywords(Arrays.asList(keywords))
                .status(1)
                .build();
    }

    private void stubCommonForTeam(Project project, Long teamId, Long ownerUserId) {
        when(managementService.requireSource(CODE)).thenReturn(source);
        when(registry.getConnector(CODE)).thenReturn(Optional.of(connector));
        when(projectMapper.selectList(any())).thenReturn(List.of(project));
        when(teamMapper.selectById(teamId))
                .thenReturn(Team.builder().id(teamId).ownerUserId(ownerUserId).build());
    }

    private ResolvedSource resolved(DataSourceConnector resolvedConnector, boolean enabled,
                                    Map<String, Object> config) {
        return ResolvedSource.builder()
                .source(source)
                .connector(resolvedConnector)
                .config(config)
                .enabled(enabled)
                .build();
    }

    private TrendDataPoint point(String keyword) {
        return TrendDataPoint.builder().keyword(keyword).build();
    }

    private void stubCommon(Project project) {
        when(managementService.requireSource(CODE)).thenReturn(source);
        when(registry.getConnector(CODE)).thenReturn(Optional.of(connector));
        when(projectMapper.selectList(any())).thenReturn(List.of(project));
    }
}
