package com.marketai.backend.ai.datasource;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.crypto.ConfigCryptoService;
import com.marketai.backend.ai.datasource.dto.ResolvedSource;
import com.marketai.backend.ai.datasource.registry.DataSourceRegistry;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.dto.datasource.UpdateDataSourceConfigRequest;
import com.marketai.backend.dto.datasource.UpdateUserDataSourceRequest;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.entity.DataSourceUserConfig;
import com.marketai.backend.entity.DataSyncLog;
import com.marketai.backend.entity.Project;
import com.marketai.backend.entity.Team;
import com.marketai.backend.mapper.DataSourceMapper;
import com.marketai.backend.mapper.DataSourceUserConfigMapper;
import com.marketai.backend.mapper.DataSyncLogMapper;
import com.marketai.backend.mapper.ProjectMapper;
import com.marketai.backend.mapper.TeamMapper;
import com.marketai.backend.mapper.TrendDataMapper;
import com.marketai.backend.security.TeamAccessService;
import com.marketai.backend.vo.datasource.DataSourceStatsVO;
import com.marketai.backend.vo.datasource.DataSourceTestResultVO;
import com.marketai.backend.vo.datasource.DataSourceVO;
import com.marketai.backend.vo.datasource.SyncLogVO;
import com.marketai.backend.vo.datasource.UserDataSourceVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("数据源管理服务单元测试")
@ExtendWith(MockitoExtension.class)
class DataSourceManagementServiceTest {

    @Mock
    private DataSourceMapper dataSourceMapper;

    @Mock
    private DataSourceUserConfigMapper userConfigMapper;

    @Mock
    private DataSyncLogMapper dataSyncLogMapper;

    @Mock
    private ProjectMapper projectMapper;

    @Mock
    private TeamMapper teamMapper;

    @Mock
    private TeamAccessService teamAccessService;

    @Mock
    private DataSourceRegistry registry;

    @Mock
    private ConfigCryptoService crypto;

    @Mock
    private SyncLogger syncLogger;

    @Mock
    private TrendDataMapper trendDataMapper;

    private DataSourceManagementService service;

    @BeforeEach
    void setUp() {
        service = new DataSourceManagementService(
                dataSourceMapper, userConfigMapper, dataSyncLogMapper, projectMapper,
                teamMapper, teamAccessService, registry, crypto, syncLogger, trendDataMapper,
                new ObjectMapper());
    }

    @Test
    @DisplayName("用户 custom_config 覆盖全局 config")
    void shouldMergeUserConfigOverGlobal() {
        DataSourceInfo source = source(1L, "weibo", true, "{\"base_url\":\"global\",\"api_key\":\"g\"}");
        DataSourceUserConfig userCfg = userConfig(1L, 1L, true, "{\"api_key\":\"u\"}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);
        when(userConfigMapper.selectOne(any())).thenReturn(userCfg);
        when(crypto.decryptSensitive(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(registry.getConnector("weibo")).thenReturn(Optional.of(mock(DataSourceConnector.class)));

        ResolvedSource resolved = service.resolve("weibo", 1L).orElseThrow();

        assertThat(resolved.isEnabled()).isTrue();
        assertThat(resolved.getConfig()).containsEntry("base_url", "global")
                .containsEntry("api_key", "u");
        assertThat(resolved.getConnector()).isNotNull();
    }

    @Test
    @DisplayName("用户关闭数据源时有效配置为禁用")
    void shouldDisableWhenUserDisabled() {
        DataSourceInfo source = source(1L, "weibo", true, "{\"base_url\":\"global\"}");
        DataSourceUserConfig userCfg = userConfig(1L, 1L, false, "{\"api_key\":\"u\"}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);
        when(userConfigMapper.selectOne(any())).thenReturn(userCfg);
        when(crypto.decryptSensitive(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(registry.getConnector("weibo")).thenReturn(Optional.empty());

        ResolvedSource resolved = service.resolve("weibo", 1L).orElseThrow();

        assertThat(resolved.isEnabled()).isFalse();
    }

    @Test
    @DisplayName("没有用户配置行时回退到全局配置")
    void shouldFallbackToGlobalWithoutUserRow() {
        DataSourceInfo source = source(1L, "weibo", true, "{\"base_url\":\"global\",\"api_key\":\"g\"}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);
        when(userConfigMapper.selectOne(any())).thenReturn(null);
        when(crypto.decryptSensitive(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ResolvedSource resolved = service.resolve("weibo", 1L).orElseThrow();

        assertThat(resolved.isEnabled()).isTrue();
        assertThat(resolved.getConfig()).containsEntry("base_url", "global")
                .containsEntry("api_key", "g");
        assertThat(resolved.getConnector()).isNull();
    }

    @Test
    @DisplayName("数据源不存在时 resolve 返回空")
    void shouldReturnEmptyWhenSourceMissing() {
        when(dataSourceMapper.selectOne(any())).thenReturn(null);

        assertThat(service.resolve("missing", 1L)).isEmpty();
    }

    @Test
    @DisplayName("无连接器时禁止启用数据源")
    void shouldRejectEnablingUnsupportedSource() {
        DataSourceInfo source = source(9L, "google_trends", false, "{}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);
        when(registry.hasConnector("google_trends")).thenReturn(false);

        assertThatThrownBy(() -> service.toggle("google_trends", true))
                .extracting("code").isEqualTo(6002);
    }

    @Test
    @DisplayName("列表接口返回的配置已脱敏，不含明文 Key")
    void shouldMaskConfigInListAll() {
        DataSourceInfo source = source(1L, "weibo", true, "{\"base_url\":\"global\",\"api_key\":\"sk-abc123\"}");
        when(dataSourceMapper.selectList(any())).thenReturn(List.of(source));
        when(crypto.maskSensitive(any())).thenReturn(Map.of("base_url", "global", "api_key", "sk-a****"));
        when(registry.hasConnector("weibo")).thenReturn(true);

        List<DataSourceVO> list = service.listAll();

        assertThat(list).hasSize(1);
        DataSourceVO vo = list.get(0);
        assertThat(vo.getConfig()).containsEntry("api_key", "sk-a****")
                .doesNotContainValue("sk-abc123");
        assertThat(vo.isConnectorAvailable()).isTrue();
    }

    @Test
    @DisplayName("没有用户配置行时 listMy 返回默认用户状态")
    void shouldReturnDefaultUserStateWhenNoUserRow() {
        DataSourceInfo source = source(1L, "weibo", true, "{\"base_url\":\"global\"}");
        when(dataSourceMapper.selectList(any())).thenReturn(List.of(source));
        when(userConfigMapper.selectList(any())).thenReturn(List.of());

        List<UserDataSourceVO> mine = service.listMy(1L);

        assertThat(mine).hasSize(1);
        UserDataSourceVO vo = mine.get(0);
        assertThat(vo.isUserEnabled()).isTrue();
        assertThat(vo.isHasCustomConfig()).isFalse();
        assertThat(vo.isEffectiveEnabled()).isTrue();
        assertThat(vo.getCustomConfig()).isNull();
    }

    @Test
    @DisplayName("更新全局配置时加密敏感字段并保存同步间隔")
    void shouldEncryptGlobalConfigOnUpdate() {
        DataSourceInfo source = source(1L, "weibo", true, "{}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);
        when(crypto.encryptSensitive(any())).thenReturn(Map.of("api_key", "enc:v1:abc"));
        when(crypto.maskSensitive(any())).thenReturn(Map.of("api_key", "sk-a****"));
        when(registry.hasConnector("weibo")).thenReturn(true);

        UpdateDataSourceConfigRequest req = new UpdateDataSourceConfigRequest();
        req.setConfig(Map.of("api_key", "sk-abc123"));
        req.setSyncIntervalHours(12);

        DataSourceVO vo = service.updateGlobalConfig("weibo", req);

        ArgumentCaptor<DataSourceInfo> captor = ArgumentCaptor.forClass(DataSourceInfo.class);
        verify(dataSourceMapper).updateById(captor.capture());
        assertThat(captor.getValue().getConfig()).contains("enc:v1:abc");
        assertThat(captor.getValue().getSyncIntervalHours()).isEqualTo(12);
        assertThat(vo.getConfig()).containsEntry("api_key", "sk-a****");
        assertThat(vo.getSyncIntervalHours()).isEqualTo(12);
    }

    @Test
    @DisplayName("同步间隔 0 表示仅手动，允许保存")
    void shouldAcceptZeroSyncIntervalForManualMode() {
        DataSourceInfo source = source(1L, "weibo", true, "{}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);
        when(crypto.maskSensitive(any())).thenReturn(Map.of());
        when(registry.hasConnector("weibo")).thenReturn(true);

        UpdateDataSourceConfigRequest req = new UpdateDataSourceConfigRequest();
        req.setSyncIntervalHours(0);

        DataSourceVO vo = service.updateGlobalConfig("weibo", req);

        ArgumentCaptor<DataSourceInfo> captor = ArgumentCaptor.forClass(DataSourceInfo.class);
        verify(dataSourceMapper).updateById(captor.capture());
        assertThat(captor.getValue().getSyncIntervalHours()).isZero();
        assertThat(vo.getSyncIntervalHours()).isZero();
    }

    @Test
    @DisplayName("同步间隔小于 0 时拒绝更新")
    void shouldRejectNegativeSyncInterval() {
        DataSourceInfo source = source(1L, "weibo", true, "{}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);

        UpdateDataSourceConfigRequest req = new UpdateDataSourceConfigRequest();
        req.setSyncIntervalHours(-1);

        assertThatThrownBy(() -> service.updateGlobalConfig("weibo", req))
                .extracting("code").isEqualTo(6003);
        verify(dataSourceMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("同步间隔大于 168 时拒绝更新")
    void shouldRejectSyncIntervalAboveMax() {
        DataSourceInfo source = source(1L, "weibo", true, "{}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);

        UpdateDataSourceConfigRequest req = new UpdateDataSourceConfigRequest();
        req.setSyncIntervalHours(169);

        assertThatThrownBy(() -> service.updateGlobalConfig("weibo", req))
                .extracting("code").isEqualTo(6003);
        verify(dataSourceMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("用户配置不存在时新建，默认启用且自定义配置为空对象")
    void shouldCreateUserConfigWithDefaults() {
        DataSourceInfo source = source(1L, "weibo", true, "{}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);
        when(userConfigMapper.selectOne(any())).thenReturn(null);
        when(crypto.encryptSensitive(any())).thenReturn(Map.of());
        when(crypto.maskSensitive(any())).thenReturn(Map.of());

        UserDataSourceVO vo = service.updateMyConfig(1L, "weibo", new UpdateUserDataSourceRequest());

        ArgumentCaptor<DataSourceUserConfig> captor = ArgumentCaptor.forClass(DataSourceUserConfig.class);
        verify(userConfigMapper).insert(captor.capture());
        assertThat(captor.getValue().getUserId()).isEqualTo(1L);
        assertThat(captor.getValue().getSourceId()).isEqualTo(1L);
        assertThat(captor.getValue().getEnabled()).isTrue();
        assertThat(captor.getValue().getCustomConfig()).isEqualTo("{}");
        assertThat(vo.isUserEnabled()).isTrue();
        assertThat(vo.isHasCustomConfig()).isFalse();
    }

    @Test
    @DisplayName("用户自定义配置只允许敏感凭据键，base_url 等键返回 6003")
    void shouldRejectNonSensitiveUserConfigKey() {
        DataSourceInfo source = source(1L, "weibo", true, "{}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);

        UpdateUserDataSourceRequest req = new UpdateUserDataSourceRequest();
        req.setCustomConfig(Map.of("base_url", "http://169.254.169.254/latest/meta-data/"));

        assertThatThrownBy(() -> service.updateMyConfig(1L, "weibo", req))
                .extracting("code").isEqualTo(6003);
        verify(userConfigMapper, never()).insert(any());
        verify(userConfigMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("resolve 忽略用户配置中的非敏感键，保留全局 base_url")
    void shouldIgnoreNonSensitiveUserKeysOnResolve() {
        DataSourceInfo source = source(1L, "weibo", true, "{\"base_url\":\"global\",\"api_key\":\"g\"}");
        DataSourceUserConfig userCfg = userConfig(1L, 1L, true,
                "{\"base_url\":\"http://169.254.169.254/\",\"api_key\":\"u\"}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);
        when(userConfigMapper.selectOne(any())).thenReturn(userCfg);
        when(crypto.decryptSensitive(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ResolvedSource resolved = service.resolve("weibo", 1L).orElseThrow();

        assertThat(resolved.getConfig())
                .containsEntry("base_url", "global")
                .containsEntry("api_key", "u");
    }

    @Test
    @DisplayName("只更新 enabled 时保留已有 custom_config")
    void shouldPreserveCustomConfigWhenOnlyEnabledUpdated() {
        DataSourceInfo source = source(1L, "weibo", true, "{}");
        DataSourceUserConfig existing = userConfig(5L, 1L, true, "{\"api_key\":\"enc:v1:abc\"}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);
        when(userConfigMapper.selectOne(any())).thenReturn(existing);
        when(crypto.decryptSensitive(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(crypto.encryptSensitive(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(crypto.maskSensitive(any())).thenReturn(Map.of("api_key", "****"));

        UpdateUserDataSourceRequest req = new UpdateUserDataSourceRequest();
        req.setEnabled(false);

        UserDataSourceVO vo = service.updateMyConfig(1L, "weibo", req);

        ArgumentCaptor<DataSourceUserConfig> captor = ArgumentCaptor.forClass(DataSourceUserConfig.class);
        verify(userConfigMapper).updateById(captor.capture());
        assertThat(captor.getValue().getEnabled()).isFalse();
        assertThat(captor.getValue().getCustomConfig()).contains("enc:v1:abc");
        assertThat(vo.isUserEnabled()).isFalse();
        assertThat(vo.isHasCustomConfig()).isTrue();
    }

    @Test
    @DisplayName("脱敏回显值不覆盖已存真实密钥")
    void shouldNotOverwriteSecretWithMaskedEcho() {
        DataSourceInfo source = source(1L, "weibo", true, "{}");
        DataSourceUserConfig existing = userConfig(5L, 1L, true, "{\"api_key\":\"enc:v1:real\"}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);
        when(userConfigMapper.selectOne(any())).thenReturn(existing);
        when(crypto.decryptSensitive(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(crypto.encryptSensitive(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(crypto.maskSensitive(any())).thenReturn(Map.of("api_key", "sk-a****"));

        UpdateUserDataSourceRequest req = new UpdateUserDataSourceRequest();
        req.setCustomConfig(Map.of("api_key", "sk-a****"));

        service.updateMyConfig(1L, "weibo", req);

        ArgumentCaptor<DataSourceUserConfig> captor = ArgumentCaptor.forClass(DataSourceUserConfig.class);
        verify(userConfigMapper).updateById(captor.capture());
        assertThat(captor.getValue().getCustomConfig())
                .contains("enc:v1:real")
                .doesNotContain("sk-a****");
    }

    @Test
    @DisplayName("全局配置更新同样忽略脱敏回显值")
    void shouldNotOverwriteGlobalSecretWithMaskedEcho() {
        DataSourceInfo source = source(1L, "weibo", true, "{\"api_key\":\"enc:v1:real\"}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);
        when(crypto.decryptSensitive(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(crypto.encryptSensitive(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(crypto.maskSensitive(any())).thenReturn(Map.of("api_key", "sk-a****"));
        when(registry.hasConnector("weibo")).thenReturn(true);

        UpdateDataSourceConfigRequest req = new UpdateDataSourceConfigRequest();
        req.setConfig(Map.of("api_key", "sk-a****"));

        service.updateGlobalConfig("weibo", req);

        ArgumentCaptor<DataSourceInfo> captor = ArgumentCaptor.forClass(DataSourceInfo.class);
        verify(dataSourceMapper).updateById(captor.capture());
        assertThat(captor.getValue().getConfig())
                .contains("enc:v1:real")
                .doesNotContain("sk-a****");
    }

    @Test
    @DisplayName("配置解密失败时 resolve 返回 6005")
    void shouldReturnCryptoErrorWhenDecryptFails() {
        DataSourceInfo source = source(1L, "weibo", true, "{\"api_key\":\"enc:v1:broken\"}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);
        when(crypto.decryptSensitive(any())).thenThrow(new IllegalArgumentException("配置解密失败"));

        assertThatThrownBy(() -> service.resolve("weibo", null))
                .extracting("code").isEqualTo(6005);
    }

    @Test
    @DisplayName("连通性测试遇到连接器异常时返回不健康")
    void shouldReportUnhealthyWhenHealthCheckThrows() {
        DataSourceInfo source = source(1L, "weibo", true, "{}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);
        when(crypto.decryptSensitive(any())).thenAnswer(invocation -> invocation.getArgument(0));
        DataSourceConnector connector = mock(DataSourceConnector.class);
        when(registry.getConnector("weibo")).thenReturn(Optional.of(connector));
        when(connector.healthCheck(any())).thenThrow(new RuntimeException("boom"));

        DataSourceTestResultVO result = service.test("weibo");

        assertThat(result.isHealthy()).isFalse();
        assertThat(result.getLatencyMs()).isGreaterThanOrEqualTo(0);
        assertThat(result.getMessage()).contains("boom");
    }

    @Test
    @DisplayName("连通性测试把解析后的有效配置传给连接器")
    void shouldPassResolvedConfigToHealthCheck() {
        DataSourceInfo source = source(1L, "weibo", true, "{\"base_url\":\"global\"}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);
        when(crypto.decryptSensitive(any())).thenAnswer(invocation -> invocation.getArgument(0));
        DataSourceConnector connector = mock(DataSourceConnector.class);
        when(registry.getConnector("weibo")).thenReturn(Optional.of(connector));
        when(connector.healthCheck(any())).thenReturn(true);

        DataSourceTestResultVO result = service.test("weibo");

        assertThat(result.isHealthy()).isTrue();
        verify(connector).healthCheck(Map.of("base_url", "global"));
    }

    @Test
    @DisplayName("连通性测试缺少连接器时抛 6002")
    void shouldRejectTestWithoutConnector() {
        DataSourceInfo source = source(9L, "google_trends", false, "{}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);
        when(crypto.decryptSensitive(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(registry.getConnector("google_trends")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.test("google_trends"))
                .extracting("code").isEqualTo(6002);
    }

    @Test
    @DisplayName("项目不存在时按团队校验抛 2001")
    void shouldRejectMissingProject() {
        when(teamAccessService.requireProject(100L, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.PROJECT_NOT_FOUND));

        assertThatThrownBy(() -> service.resolveForProject("weibo", 100L))
                .extracting("code").isEqualTo(2001);
    }

    @Test
    @DisplayName("项目不属于当前团队时抛 8002")
    void shouldRejectForeignProject() {
        when(teamAccessService.requireProject(100L, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        assertThatThrownBy(() -> service.resolveForProject("weibo", 100L))
                .extracting("code").isEqualTo(8002);
    }

    @Test
    @DisplayName("项目级同步配置使用团队 owner 的用户配置")
    void shouldResolveProjectConfigWithTeamOwner() {
        Project project = Project.builder().id(100L).teamId(5L).userId(1L).build();
        when(teamAccessService.requireProject(100L, Role.EDITOR)).thenReturn(project);
        when(teamMapper.selectById(5L)).thenReturn(Team.builder().id(5L).ownerUserId(90L).build());
        DataSourceInfo source = source(1L, "weibo", true, "{}");
        when(dataSourceMapper.selectOne(any())).thenReturn(source);
        when(userConfigMapper.selectOne(any())).thenReturn(null);
        when(crypto.decryptSensitive(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(registry.getConnector("weibo")).thenReturn(Optional.empty());

        // 纯单元测试没有 MyBatis 上下文，手动初始化实体表信息以解析 Lambda 列名与参数
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), DataSourceUserConfig.class);

        service.resolveForProject("weibo", 100L);

        // 必须按团队 owner 查询用户配置, 而不是项目创建者
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<DataSourceUserConfig>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(userConfigMapper).selectOne(captor.capture());
        AbstractWrapper<DataSourceUserConfig, ?, ?> wrapper = (AbstractWrapper<DataSourceUserConfig, ?, ?>) captor.getValue();
        wrapper.getSqlSegment();
        assertThat(wrapper.getParamNameValuePairs().values()).contains(90L);
        verify(teamMapper).selectById(5L);
    }

    @Test
    @DisplayName("普通用户没有项目时日志返回空页，不查询日志")
    void shouldReturnEmptyLogPageWhenUserHasNoProjects() {
        when(projectMapper.selectList(any())).thenReturn(List.of());

        Page<SyncLogVO> page = service.listLogs(1L, false, 1, 10, null, null, null);

        assertThat(page.getRecords()).isEmpty();
        assertThat(page.getTotal()).isZero();
        verifyNoInteractions(syncLogger);
    }

    @Test
    @DisplayName("管理员查看日志时不按项目过滤并补充源编码")
    void shouldDelegateAdminLogsWithoutProjectFilter() {
        DataSourceInfo source = source(1L, "weibo", true, "{}");
        when(dataSourceMapper.selectList(any())).thenReturn(List.of(source));
        DataSyncLog log = DataSyncLog.builder()
                .id(1L).sourceId(1L).projectId(2L).syncType("manual").status("success")
                .recordsCount(3).durationMs(10)
                .startedAt(LocalDateTime.now()).completedAt(LocalDateTime.now())
                .build();
        Page<DataSyncLog> dbPage = new Page<>(1, 10, 1);
        dbPage.setRecords(List.of(log));
        when(syncLogger.getRecentLogs(1, 10, null, null, null, null)).thenReturn(dbPage);

        Page<SyncLogVO> result = service.listLogs(9L, true, 1, 10, null, null, null);

        assertThat(result.getTotal()).isEqualTo(1);
        assertThat(result.getRecords()).hasSize(1);
        assertThat(result.getRecords().get(0).getSourceCode()).isEqualTo("weibo");
        verify(syncLogger).getRecentLogs(1, 10, null, null, null, null);
    }

    @Test
    @DisplayName("普通用户按项目查询日志前校验团队权限")
    void shouldVerifyProjectTeamBeforeListingLogs() {
        when(teamAccessService.requireProject(100L, Role.VIEWER))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        assertThatThrownBy(() -> service.listLogs(1L, false, 1, 10, null, 100L, null))
                .extracting("code").isEqualTo(8002);
        verifyNoInteractions(syncLogger);
    }

    @Test
    @DisplayName("管理员按任意项目过滤日志时不做归属校验，查询包含该 projectId")
    void shouldAllowAdminToFilterLogsByAnyProject() {
        // 纯单元测试没有 MyBatis 上下文，手动初始化实体表信息以解析 Lambda 列名
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), DataSyncLog.class);
        DataSyncLogMapper logMapper = mock(DataSyncLogMapper.class);
        SyncLogger realLogger = new SyncLogger(logMapper, mock(TrendDataMapper.class),
                mock(ApplicationEventPublisher.class));
        DataSourceManagementService adminService = new DataSourceManagementService(
                dataSourceMapper, userConfigMapper, dataSyncLogMapper, projectMapper,
                teamMapper, teamAccessService, registry, crypto, realLogger, trendDataMapper,
                new ObjectMapper());
        when(dataSourceMapper.selectList(any())).thenReturn(List.of(source(1L, "weibo", true, "{}")));
        when(logMapper.selectPage(any(), any())).thenReturn(new Page<>(1, 10, 0));

        adminService.listLogs(1L, true, 1, 10, null, 100L, null);

        ArgumentCaptor<Wrapper<DataSyncLog>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(logMapper).selectPage(any(), captor.capture());
        assertThat(captor.getValue().getSqlSegment()).contains("project_id");
        verify(projectMapper, never()).selectById(any());
        verifyNoInteractions(teamAccessService);
    }

    @Test
    @DisplayName("统计今日同步、近 N 天聚合与逐源明细")
    void shouldAggregateStats() {
        DataSourceInfo weibo = source(1L, "weibo", true, "{}");
        DataSourceInfo google = source(2L, "google_trends", true, "{}");
        google.setStatus(DataSourceInfo.STATUS_ERROR);
        when(dataSourceMapper.selectList(any())).thenReturn(List.of(weibo, google));

        LocalDateTime now = LocalDateTime.now();
        when(dataSyncLogMapper.selectList(any())).thenReturn(List.of(
                DataSyncLog.builder().sourceId(1L).status("success").recordsCount(10).startedAt(now).build(),
                DataSyncLog.builder().sourceId(1L).status("failed").recordsCount(0).startedAt(now).build(),
                DataSyncLog.builder().sourceId(2L).status("success").recordsCount(20).startedAt(now).build(),
                // recordsCount 为 null 时按 0 计入，不影响记录数合计
                DataSyncLog.builder().sourceId(2L).status("success").recordsCount(null).startedAt(now).build()));
        when(trendDataMapper.selectAvgConfidence(any(), any(LocalDate.class)))
                .thenReturn(new BigDecimal("0.85"));
        when(syncLogger.getSourceStats(1L, 7)).thenReturn(SyncLogger.SourceStats.builder()
                .avgConfidence(new BigDecimal("0.90")).build());
        when(syncLogger.getSourceStats(2L, 7)).thenReturn(SyncLogger.SourceStats.builder()
                .avgConfidence(new BigDecimal("0.50")).build());

        DataSourceStatsVO stats = service.stats(7);

        assertThat(stats.getEnabledSourceCount()).isEqualTo(2);
        assertThat(stats.getErrorSourceCount()).isEqualTo(1);
        assertThat(stats.getToday().getSyncs()).isEqualTo(4);
        assertThat(stats.getToday().getSuccess()).isEqualTo(3);
        assertThat(stats.getToday().getFailed()).isEqualTo(1);
        assertThat(stats.getToday().getRecords()).isEqualTo(30L);
        assertThat(stats.getLast7Days().getSuccessRate()).isCloseTo(3.0 / 4.0, within(1e-9));
        assertThat(stats.getLast7Days().getRecords()).isEqualTo(30L);
        assertThat(stats.getLast7Days().getAvgConfidence()).isEqualByComparingTo("0.85");
        assertThat(stats.getSources()).extracting(DataSourceStatsVO.SourceItem::getCode)
                .containsExactly("weibo", "google_trends");
        assertThat(stats.getSources().get(0).getTodaySyncs()).isEqualTo(2L);
        assertThat(stats.getSources().get(1).getTodaySyncs()).isEqualTo(2L);
        assertThat(stats.getSources().get(0).getTodayRecords()).isEqualTo(10L);
        assertThat(stats.getSources().get(1).getTodayRecords()).isEqualTo(20L);
        assertThat(stats.getSources().get(0).getAvgConfidence()).isEqualByComparingTo("0.90");

        // 7 天窗口包含今天：起点应为 6 天前
        ArgumentCaptor<LocalDate> dateCaptor = ArgumentCaptor.forClass(LocalDate.class);
        verify(trendDataMapper).selectAvgConfidence(any(), dateCaptor.capture());
        assertThat(dateCaptor.getValue()).isEqualTo(LocalDate.now().minusDays(6));
    }

    private static DataSourceInfo source(Long id, String code, boolean enabled, String config) {
        return DataSourceInfo.builder()
                .id(id)
                .code(code)
                .name(code)
                .category("social")
                .enabled(enabled)
                .syncIntervalHours(6)
                .config(config)
                .status(enabled ? DataSourceInfo.STATUS_HEALTHY : DataSourceInfo.STATUS_DISABLED)
                .build();
    }

    private static DataSourceUserConfig userConfig(Long id, Long sourceId, boolean enabled, String customConfig) {
        return DataSourceUserConfig.builder()
                .id(id)
                .userId(1L)
                .sourceId(sourceId)
                .enabled(enabled)
                .customConfig(customConfig)
                .build();
    }
}
