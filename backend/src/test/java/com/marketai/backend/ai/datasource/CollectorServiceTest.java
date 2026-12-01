package com.marketai.backend.ai.datasource;

import com.marketai.backend.ai.datasource.dto.ResolvedSource;
import com.marketai.backend.ai.datasource.dto.SyncProgressMessage;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.health.HealthChecker;
import com.marketai.backend.ai.datasource.registry.DataSourceConfig;
import com.marketai.backend.ai.datasource.registry.DataSourceRegistry;
import com.marketai.backend.ai.datasource.ws.SyncProgressWebSocketHandler;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.entity.Project;
import com.marketai.backend.mapper.DataSourceMapper;
import com.marketai.backend.mapper.ProjectMapper;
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

    @BeforeEach
    void setUp() {
        DataSourceConfig config = new DataSourceConfig();
        config.setSyncSemaphorePermits(5);
        connector = mock(DataSourceConnector.class);
        service = new CollectorService(managementService, registry, dataSourceMapper, projectMapper,
                collectorQueue, syncLogger, healthChecker, progressHandler, config);
        // 测试中关闭重试退避等待，避免真实睡眠
        ReflectionTestUtils.setField(service, "retryBackoffMs", 0L);

        source = DataSourceInfo.builder().id(1L).code(CODE).enabled(true).build();
        ctx = new SyncLogger.SyncContext(1L, null, "manual", LocalDateTime.now());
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
        when(connector.fetch(eq("AI客服"), any(LocalDate.class), any(LocalDate.class), eq(config)))
                .thenReturn(List.of(point));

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

        verify(connector, never()).fetch(anyString(), any(LocalDate.class), any(LocalDate.class), anyMap());
        verify(syncLogger).finish(ctx, 0, "success", null);
    }

    @Test
    void shouldRecordPartialWhenSomeKeywordsFail() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project project = project(100L, 1L, "AI客服", "价格监控");
        stubCommon(project);
        when(managementService.resolve(CODE, 1L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(connector.fetch(eq("AI客服"), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenThrow(new RuntimeException("接口超时"));
        when(connector.fetch(eq("价格监控"), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenReturn(List.of(point("价格监控")));

        service.collectSourceForAllProjects(CODE, "manual");

        // 第一个关键词重试 3 次，第二个关键词成功 1 次
        verify(connector, times(3)).fetch(eq("AI客服"), any(LocalDate.class), any(LocalDate.class), anyMap());
        verify(connector, times(1)).fetch(eq("价格监控"), any(LocalDate.class), any(LocalDate.class), anyMap());
        verify(syncLogger).finish(eq(ctx), eq(1), eq("partial"), contains("AI客服"));
        verify(healthChecker).recordSuccess(1L);
        verify(healthChecker, never()).recordFailure(anyLong());
    }

    @Test
    void shouldMarkFailedWhenAllKeywordsFail() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project project = project(100L, 1L, "AI客服");
        stubCommon(project);
        when(managementService.resolve(CODE, 1L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(connector.fetch(anyString(), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenThrow(new RuntimeException("数据源不可用"));

        service.collectSourceForAllProjects(CODE, "manual");

        verify(connector, times(3)).fetch(anyString(), any(LocalDate.class), any(LocalDate.class), anyMap());
        verify(syncLogger).finish(eq(ctx), eq(0), eq("failed"), contains("AI客服"));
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
    void shouldSendKeywordProgressToProjectOwnerOnly() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project project = project(100L, 7L, "AI客服");
        stubCommon(project);
        when(managementService.resolve(CODE, 7L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(connector.fetch(eq("AI客服"), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenReturn(List.of(point("AI客服")));

        service.collectSourceForAllProjects(CODE, "manual");

        ArgumentCaptor<SyncProgressMessage> captor = ArgumentCaptor.forClass(SyncProgressMessage.class);
        verify(progressHandler).broadcastToUser(eq(7L), captor.capture());
        assertThat(captor.getValue().getKeyword()).isEqualTo("AI客服");
        // 源级开始/完成事件走聚合广播，不含 keyword/projectId
        verify(progressHandler, times(2)).broadcast(any(SyncProgressMessage.class));
    }

    @Test
    void shouldNotLeakKeywordOrProjectIdInAggregateBroadcast() {
        when(syncLogger.start(any(), any(), any())).thenReturn(ctx);
        Project project = project(100L, 7L, "AI客服");
        stubCommon(project);
        when(managementService.resolve(CODE, 7L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        // 异常文本刻意嵌入关键词与项目ID, 聚合广播不得原样带出
        when(connector.fetch(anyString(), any(LocalDate.class), any(LocalDate.class), anyMap()))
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
        when(connector.fetch(eq("AI客服"), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenReturn(List.of(point("AI客服")));

        service.collectFromSource(CODE, 100L, List.of("AI客服"), "manual");

        // 开始、关键词进度、完成三条项目级事件都只发给项目所有者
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
        when(connector.fetch(anyString(), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenThrow(new RuntimeException("数据源不可用"));

        service.collectFromSource(CODE, 100L, List.of("AI客服"), "manual");

        verify(syncLogger).finish(eq(ctx), eq(0), eq("failed"), contains("AI客服"));
        verify(healthChecker, never()).recordFailure(anyLong());
        verify(healthChecker, never()).recordSuccess(anyLong());
    }

    @Test
    void shouldNotLeakSemaphoreWhenSyncLoggerStartFails() {
        Project project = project(100L, 1L, "AI客服");
        stubCommon(project);
        when(managementService.resolve(CODE, 1L))
                .thenReturn(Optional.of(resolved(connector, true, Map.of())));
        when(connector.fetch(eq("AI客服"), any(LocalDate.class), any(LocalDate.class), anyMap()))
                .thenReturn(List.of(point("AI客服")));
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

    private Project project(Long id, Long userId, String... keywords) {
        return Project.builder()
                .id(id)
                .userId(userId)
                .keywords(List.of(keywords))
                .status(1)
                .build();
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
