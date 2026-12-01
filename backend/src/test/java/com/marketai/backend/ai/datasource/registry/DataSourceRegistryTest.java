package com.marketai.backend.ai.datasource.registry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.mapper.DataSourceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("数据源连接器注册中心单元测试")
@ExtendWith(MockitoExtension.class)
class DataSourceRegistryTest {

    @Mock
    private DataSourceMapper dataSourceMapper;

    private DataSourceConnector weiboConnector;
    private DataSourceConnector baiduConnector;
    private DataSourceConfig dataSourceConfig;

    @BeforeEach
    void setUp() {
        weiboConnector = mock(DataSourceConnector.class);
        when(weiboConnector.getSourceName()).thenReturn("weibo");

        baiduConnector = mock(DataSourceConnector.class);
        when(baiduConnector.getSourceName()).thenReturn("baidu_index");

        dataSourceConfig = new DataSourceConfig();
        dataSourceConfig.setSources(List.of(
                sourceDefault("weibo", true),
                sourceDefault("baidu_index", true),
                sourceDefault("google_trends", false)
        ));
    }

    @Test
    @DisplayName("按 getSourceName() 索引连接器，未知编码返回空")
    void shouldIndexConnectorsBySourceName() {
        DataSourceRegistry registry = newRegistry();

        assertThat(registry.getConnector("weibo")).containsSame(weiboConnector);
        assertThat(registry.getConnector("missing")).isEmpty();
        assertThat(registry.getAllConnectors()).hasSize(2);
        assertThat(registry.hasConnector("baidu_index")).isTrue();
        assertThat(registry.hasConnector("missing")).isFalse();
    }

    @Test
    @DisplayName("启动时按默认配置补齐缺失的数据源记录，不覆盖已存在行")
    void shouldSeedMissingSourcesOnStartup() {
        when(dataSourceMapper.selectList(any()))
                .thenReturn(List.of(DataSourceInfo.builder().code("weibo").build()));

        DataSourceRegistry registry = newRegistry();
        registry.run(null);

        ArgumentCaptor<DataSourceInfo> captor = ArgumentCaptor.forClass(DataSourceInfo.class);
        verify(dataSourceMapper, times(2)).insert(captor.capture());

        List<DataSourceInfo> inserted = captor.getAllValues();
        assertThat(inserted)
                .extracting(DataSourceInfo::getCode)
                .containsExactlyInAnyOrder("baidu_index", "google_trends");

        DataSourceInfo baidu = findByCode(inserted, "baidu_index");
        assertThat(baidu.getStatus()).isEqualTo(DataSourceInfo.STATUS_HEALTHY);
        assertThat(baidu.getEnabled()).isTrue();
        assertThat(baidu.getConfig()).contains("base_url");

        DataSourceInfo google = findByCode(inserted, "google_trends");
        assertThat(google.getStatus()).isEqualTo(DataSourceInfo.STATUS_DISABLED);
        assertThat(google.getEnabled()).isFalse();
        assertThat(google.getCreatedAt()).isNull();
        assertThat(google.getUpdatedAt()).isNull();
    }

    @Test
    @DisplayName("查询已有数据源失败时只记录日志，不中断启动")
    void shouldNotThrowWhenSeedingFails() {
        when(dataSourceMapper.selectList(any())).thenThrow(new RuntimeException("db down"));

        DataSourceRegistry registry = newRegistry();

        assertThatCode(() -> registry.run(null)).doesNotThrowAnyException();
        verify(dataSourceMapper, never()).insert(any());
    }

    private DataSourceRegistry newRegistry() {
        return new DataSourceRegistry(
                List.of(weiboConnector, baiduConnector),
                dataSourceMapper,
                dataSourceConfig,
                new ObjectMapper());
    }

    private static DataSourceConfig.SourceDefault sourceDefault(String code, boolean enabled) {
        DataSourceConfig.SourceDefault def = new DataSourceConfig.SourceDefault();
        def.setCode(code);
        def.setName(code);
        def.setCategory("search");
        def.setEnabled(enabled);
        def.setConfig(Map.of("base_url", "https://example.com"));
        return def;
    }

    private static DataSourceInfo findByCode(List<DataSourceInfo> rows, String code) {
        return rows.stream()
                .filter(row -> code.equals(row.getCode()))
                .findFirst()
                .orElseThrow();
    }
}
