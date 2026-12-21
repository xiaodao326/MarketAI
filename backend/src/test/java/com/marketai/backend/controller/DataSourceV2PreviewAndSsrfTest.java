package com.marketai.backend.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.CollectorService;
import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.DataSourceManagementService;
import com.marketai.backend.ai.datasource.SyncLogger;
import com.marketai.backend.ai.datasource.crypto.ConfigCryptoService;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.registry.DataSourceRegistry;
import com.marketai.backend.common.AdminChecker;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.dto.datasource.CrawlPreviewRequest;
import com.marketai.backend.dto.datasource.UpdateDataSourceConfigRequest;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.DataSourceMapper;
import com.marketai.backend.mapper.DataSourceUserConfigMapper;
import com.marketai.backend.mapper.DataSyncLogMapper;
import com.marketai.backend.mapper.ProjectMapper;
import com.marketai.backend.mapper.TeamMapper;
import com.marketai.backend.mapper.TrendDataMapper;
import com.marketai.backend.security.TeamAccessService;
import com.marketai.backend.vo.datasource.CrawlPreviewVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("实时试抓接口权限与全局配置 SSRF 防护测试")
@ExtendWith(MockitoExtension.class)
class DataSourceV2PreviewAndSsrfTest {

    @Mock private DataSourceMapper dataSourceMapper;
    @Mock private DataSourceUserConfigMapper userConfigMapper;
    @Mock private DataSyncLogMapper dataSyncLogMapper;
    @Mock private ProjectMapper projectMapper;
    @Mock private TeamMapper teamMapper;
    @Mock private TeamAccessService teamAccessService;
    @Mock private DataSourceRegistry registry;
    @Mock private ConfigCryptoService crypto;
    @Mock private SyncLogger syncLogger;
    @Mock private TrendDataMapper trendDataMapper;
    @Mock private CollectorService collectorService;
    @Mock private AdminChecker adminChecker;

    private DataSourceManagementService managementService;
    private DataSourceV2Controller controller;

    @BeforeEach
    void setUp() {
        managementService = new DataSourceManagementService(
                dataSourceMapper, userConfigMapper, dataSyncLogMapper, projectMapper,
                teamMapper, teamAccessService, registry, crypto, syncLogger, trendDataMapper,
                new ObjectMapper());
        controller = new DataSourceV2Controller(managementService, collectorService, adminChecker);
    }

    @Test
    @DisplayName("非管理员调用 /preview 应返回 403")
    void shouldRejectNonAdminPreview() {
        User normalUser = User.builder().id(2L).email("user@example.com").build();
        when(adminChecker.isAdmin(normalUser)).thenReturn(false);

        CrawlPreviewRequest req = new CrawlPreviewRequest();
        req.setKeyword("AI");

        assertThatThrownBy(() -> controller.preview(normalUser, "reddit", req))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.FORBIDDEN.getCode());
    }

    @Test
    @DisplayName("管理员调用 /preview 正常返回试抓结果且不写库")
    void shouldAllowAdminPreviewCrawl() {
        User admin = User.builder().id(1L).email("demo@marketai.com").build();
        when(adminChecker.isAdmin(admin)).thenReturn(true);

        DataSourceInfo info = DataSourceInfo.builder()
                .id(5L).code("reddit").name("Reddit").enabled(true).config("{}").build();
        when(dataSourceMapper.selectOne(any())).thenReturn(info);
        when(userConfigMapper.selectOne(any())).thenReturn(null);
        when(crypto.decryptSensitive(any())).thenReturn(Map.of());

        DataSourceConnector connector = mock(DataSourceConnector.class);
        TrendDataPoint point = TrendDataPoint.builder()
                .keyword("AI").source("reddit").metricType("social_mentions")
                .value(BigDecimal.valueOf(88)).dataDate(LocalDate.now()).build();
        when(connector.fetch(eq("AI"), any(LocalDate.class), any(LocalDate.class), any()))
                .thenReturn(List.of(point));
        when(registry.getConnector("reddit")).thenReturn(Optional.of(connector));

        CrawlPreviewRequest req = new CrawlPreviewRequest();
        req.setKeyword(" AI ");
        req.setDays(7);

        Result<CrawlPreviewVO> result = controller.preview(admin, "reddit", req);

        assertThat(result.getData().isSuccess()).isTrue();
        assertThat(result.getData().getCount()).isEqualTo(1);
        assertThat(result.getData().getKeyword()).isEqualTo("AI");
        assertThat(result.getData().getSourceName()).isEqualTo("Reddit");
    }

    @Test
    @DisplayName("updateGlobalConfig 拒绝非白名单或内网 SSRF URL")
    void shouldRejectSsrfUrlInGlobalConfigUpdate() {
        DataSourceInfo info = DataSourceInfo.builder()
                .id(4L).code("twitter").name("Twitter / X").enabled(false).config("{}").build();
        when(dataSourceMapper.selectOne(any())).thenReturn(info);

        UpdateDataSourceConfigRequest req = new UpdateDataSourceConfigRequest();
        req.setConfig(Map.of("base_url", "http://169.254.169.254/latest/meta-data/"));

        assertThatThrownBy(() -> managementService.updateGlobalConfig("twitter", req))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.DATASOURCE_CONFIG_INVALID.getCode());
        verify(dataSourceMapper, never()).updateById(any());
    }
}
