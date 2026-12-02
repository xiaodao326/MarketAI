package com.marketai.backend.ai.datasource.health;

import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.DataSourceManagementService;
import com.marketai.backend.ai.datasource.dto.ResolvedSource;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.mapper.DataSourceMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("数据源健康检查单元测试")
@ExtendWith(MockitoExtension.class)
class HealthCheckerTest {

    @Mock
    private DataSourceMapper dataSourceMapper;

    @Mock
    private DataSourceManagementService managementService;

    @Test
    @DisplayName("连续失败三次：前两次 warning，第三次 error，降频档位升到 1")
    void shouldMoveWarningThenErrorAfterThreeFailures() {
        DataSourceInfo source = enabledSource(1L, "weibo");
        when(dataSourceMapper.selectList(any())).thenReturn(List.of(source));
        DataSourceConnector connector = mock(DataSourceConnector.class);
        when(managementService.resolve("weibo", null))
                .thenReturn(Optional.of(resolved(connector, Map.of())));
        when(connector.healthCheck(anyMap())).thenReturn(false);

        HealthChecker checker = new HealthChecker(dataSourceMapper, managementService);
        checker.checkAll(); // status=warning
        checker.checkAll(); // status=warning
        checker.checkAll(); // status=error

        ArgumentCaptor<DataSourceInfo> captor = ArgumentCaptor.forClass(DataSourceInfo.class);
        verify(dataSourceMapper, times(3)).updateById(captor.capture());
        assertThat(captor.getAllValues().get(0).getStatus()).isEqualTo("warning");
        assertThat(captor.getAllValues().get(1).getStatus()).isEqualTo("warning");
        assertThat(captor.getAllValues().get(2).getStatus()).isEqualTo("error");
        assertThat(checker.getFailureCount(1L)).isEqualTo(3);
        assertThat(checker.getBackoffTier(1L)).isEqualTo(1);
        // 每次检查都要写入最近检查时间
        assertThat(captor.getAllValues()).allSatisfy(row -> assertThat(row.getLastHealthCheckAt()).isNotNull());
    }

    @Test
    @DisplayName("健康检查成功后状态恢复 healthy 并清零失败计数")
    void shouldResetOnSuccess() {
        DataSourceInfo source = enabledSource(1L, "weibo");
        when(dataSourceMapper.selectList(any())).thenReturn(List.of(source));
        DataSourceConnector connector = mock(DataSourceConnector.class);
        when(managementService.resolve("weibo", null))
                .thenReturn(Optional.of(resolved(connector, Map.of())));
        when(connector.healthCheck(anyMap())).thenReturn(true);

        HealthChecker checker = new HealthChecker(dataSourceMapper, managementService);
        // 先累计三次失败
        checker.recordFailure(1L);
        checker.recordFailure(1L);
        checker.recordFailure(1L);
        assertThat(checker.getBackoffTier(1L)).isEqualTo(1);

        // 再让健康检查通过
        checker.checkAll();

        ArgumentCaptor<DataSourceInfo> captor = ArgumentCaptor.forClass(DataSourceInfo.class);
        verify(dataSourceMapper).updateById(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("healthy");
        assertThat(captor.getValue().getLastHealthCheckAt()).isNotNull();
        assertThat(checker.getFailureCount(1L)).isZero();
        assertThat(checker.getBackoffTier(1L)).isZero();
    }

    @Test
    @DisplayName("健康检查使用解析后的有效配置")
    void shouldPassResolvedConfigToHealthCheck() {
        DataSourceInfo source = enabledSource(1L, "weibo");
        when(dataSourceMapper.selectList(any())).thenReturn(List.of(source));
        DataSourceConnector connector = mock(DataSourceConnector.class);
        Map<String, Object> config = Map.of("base_url", "https://weibo.com");
        when(managementService.resolve("weibo", null))
                .thenReturn(Optional.of(resolved(connector, config)));
        when(connector.healthCheck(config)).thenReturn(true);

        HealthChecker checker = new HealthChecker(dataSourceMapper, managementService);
        checker.checkAll();

        // 与 test() 语义一致：使用 resolve 合并后的配置调用带配置的健康检查
        verify(connector).healthCheck(config);
    }

    @Test
    @DisplayName("已禁用数据源被跳过，不解析配置也不触发检查")
    void shouldSkipDisabled() {
        DataSourceInfo source = DataSourceInfo.builder()
                .id(2L)
                .code("weibo")
                .enabled(false)
                .status(DataSourceInfo.STATUS_DISABLED)
                .build();
        when(dataSourceMapper.selectList(any())).thenReturn(List.of(source));

        HealthChecker checker = new HealthChecker(dataSourceMapper, managementService);
        checker.checkAll();

        verify(managementService, never()).resolve(anyString(), any());
        verify(dataSourceMapper, never()).updateById(any());
        assertThat(checker.getFailureCount(2L)).isZero();
    }

    @Test
    @DisplayName("解析不到数据源属于永久配置错误，一次检查即标记 error")
    void shouldMarkErrorWhenResolveEmpty() {
        DataSourceInfo source = enabledSource(3L, "google_trends");
        when(dataSourceMapper.selectList(any())).thenReturn(List.of(source));
        when(managementService.resolve("google_trends", null)).thenReturn(Optional.empty());

        HealthChecker checker = new HealthChecker(dataSourceMapper, managementService);
        checker.checkAll();

        ArgumentCaptor<DataSourceInfo> captor = ArgumentCaptor.forClass(DataSourceInfo.class);
        verify(dataSourceMapper).updateById(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("error");
        assertThat(captor.getValue().getLastHealthCheckAt()).isNotNull();
        assertThat(checker.getFailureCount(3L)).isEqualTo(1);
        assertThat(checker.getBackoffTier(3L)).isZero();
    }

    @Test
    @DisplayName("连接器缺失属于永久配置错误，一次检查即标记 error")
    void shouldMarkErrorWhenConnectorMissing() {
        DataSourceInfo source = enabledSource(3L, "google_trends");
        when(dataSourceMapper.selectList(any())).thenReturn(List.of(source));
        when(managementService.resolve("google_trends", null))
                .thenReturn(Optional.of(resolved(null, Map.of())));

        HealthChecker checker = new HealthChecker(dataSourceMapper, managementService);
        checker.checkAll();

        ArgumentCaptor<DataSourceInfo> captor = ArgumentCaptor.forClass(DataSourceInfo.class);
        verify(dataSourceMapper).updateById(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("error");
        assertThat(captor.getValue().getLastHealthCheckAt()).isNotNull();
        // 计数仍照常累加
        assertThat(checker.getFailureCount(3L)).isEqualTo(1);
        assertThat(checker.getBackoffTier(3L)).isZero();
    }

    @Test
    @DisplayName("单个数据源检查抛异常不影响后续数据源")
    void shouldContinueAfterSourceException() {
        DataSourceInfo failing = enabledSource(4L, "weibo");
        DataSourceInfo healthy = enabledSource(5L, "baidu_index");
        when(dataSourceMapper.selectList(any())).thenReturn(List.of(failing, healthy));

        DataSourceConnector broken = mock(DataSourceConnector.class);
        DataSourceConnector ok = mock(DataSourceConnector.class);
        when(managementService.resolve("weibo", null))
                .thenReturn(Optional.of(resolved(broken, Map.of())));
        when(managementService.resolve("baidu_index", null))
                .thenReturn(Optional.of(resolved(ok, Map.of())));
        when(broken.healthCheck(anyMap())).thenThrow(new RuntimeException("timeout"));
        when(ok.healthCheck(anyMap())).thenReturn(true);

        HealthChecker checker = new HealthChecker(dataSourceMapper, managementService);
        checker.checkAll();

        verify(ok).healthCheck(anyMap());
        ArgumentCaptor<DataSourceInfo> captor = ArgumentCaptor.forClass(DataSourceInfo.class);
        verify(dataSourceMapper, times(2)).updateById(captor.capture());
        assertThat(captor.getAllValues().get(0).getStatus()).isEqualTo("warning");
        assertThat(captor.getAllValues().get(1).getStatus()).isEqualTo("healthy");
        assertThat(checker.getFailureCount(4L)).isEqualTo(1);
        assertThat(checker.getFailureCount(5L)).isZero();
    }

    /** 构造解析后的数据源，连接器可能为 null。 */
    private static ResolvedSource resolved(DataSourceConnector connector, Map<String, Object> config) {
        return ResolvedSource.builder()
                .connector(connector)
                .config(config)
                .enabled(true)
                .build();
    }

    /** 构造一个启用状态的数据源行。 */
    private static DataSourceInfo enabledSource(Long id, String code) {
        return DataSourceInfo.builder()
                .id(id)
                .code(code)
                .enabled(true)
                .status(DataSourceInfo.STATUS_HEALTHY)
                .build();
    }
}
