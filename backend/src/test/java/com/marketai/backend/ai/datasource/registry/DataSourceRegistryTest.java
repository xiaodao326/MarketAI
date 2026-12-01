package com.marketai.backend.ai.datasource.registry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.crypto.ConfigCryptoService;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.mapper.DataSourceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.env.MockEnvironment;

import java.util.Base64;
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

    @Mock
    private ConfigCryptoService crypto;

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
                // 默认启用但无连接器：应落库为 disabled
                sourceDefault("google_trends", true)
        ));
    }

    @Test
    @DisplayName("按 getSourceName() 索引连接器，未知编码返回空")
    void shouldIndexConnectorsBySourceName() {
        DataSourceRegistry registry = newRegistry(crypto);

        assertThat(registry.getConnector("weibo")).containsSame(weiboConnector);
        assertThat(registry.getConnector("missing")).isEmpty();
        assertThat(registry.getAllConnectors()).hasSize(2);
        assertThat(registry.hasConnector("baidu_index")).isTrue();
        assertThat(registry.hasConnector("missing")).isFalse();
    }

    @Test
    @DisplayName("启动时按默认配置补齐缺失的数据源记录，不覆盖已存在行")
    void shouldSeedMissingSourcesOnStartup() {
        stubPassThroughCrypto();
        when(dataSourceMapper.selectList(any()))
                .thenReturn(List.of(DataSourceInfo.builder().code("weibo").build()));

        DataSourceRegistry registry = newRegistry(crypto);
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
    @DisplayName("默认启用但缺少连接器的数据源按禁用初始化")
    void shouldSeedUnsupportedEnabledSourceAsDisabled() {
        stubPassThroughCrypto();
        DataSourceConfig config = new DataSourceConfig();
        config.setSources(List.of(sourceDefault("google_trends", true)));
        dataSourceConfig = config;
        when(dataSourceMapper.selectList(any())).thenReturn(List.of());

        DataSourceRegistry registry = newRegistry(crypto);
        registry.run(null);

        ArgumentCaptor<DataSourceInfo> captor = ArgumentCaptor.forClass(DataSourceInfo.class);
        verify(dataSourceMapper).insert(captor.capture());
        DataSourceInfo google = captor.getValue();
        assertThat(google.getEnabled()).isFalse();
        assertThat(google.getStatus()).isEqualTo(DataSourceInfo.STATUS_DISABLED);
    }

    @Test
    @DisplayName("默认配置中的敏感字段加密后入库，带 enc:v1: 前缀")
    void shouldEncryptSensitiveDefaultConfig() {
        ConfigCryptoService realCrypto = new ConfigCryptoService(zeroKeyConfig(), new MockEnvironment());
        DataSourceConfig config = new DataSourceConfig();
        DataSourceConfig.SourceDefault weibo = sourceDefault("weibo", true);
        weibo.setConfig(Map.of("base_url", "https://example.com", "api_key", "sk-123456"));
        config.setSources(List.of(weibo));
        dataSourceConfig = config;
        when(dataSourceMapper.selectList(any())).thenReturn(List.of());

        DataSourceRegistry registry = newRegistry(realCrypto);
        registry.run(null);

        ArgumentCaptor<DataSourceInfo> captor = ArgumentCaptor.forClass(DataSourceInfo.class);
        verify(dataSourceMapper).insert(captor.capture());
        String stored = captor.getValue().getConfig();
        assertThat(stored).contains("enc:v1:").doesNotContain("sk-123456");
    }

    @Test
    @DisplayName("单条插入失败不影响后续缺失记录的补齐")
    void shouldContinueSeedingAfterSingleInsertFailure() {
        stubPassThroughCrypto();
        when(dataSourceMapper.selectList(any())).thenReturn(List.of());
        when(dataSourceMapper.insert(any()))
                .thenThrow(new RuntimeException("duplicate"))
                .thenReturn(1)
                .thenReturn(1);

        DataSourceRegistry registry = newRegistry(crypto);

        assertThatCode(() -> registry.run(null)).doesNotThrowAnyException();
        // 三个默认源都应尝试插入，而不是在第一次失败后中断
        verify(dataSourceMapper, times(3)).insert(any());
    }

    @Test
    @DisplayName("查询已有数据源失败时只记录日志，不中断启动")
    void shouldNotThrowWhenSeedingFails() {
        when(dataSourceMapper.selectList(any())).thenThrow(new RuntimeException("db down"));

        DataSourceRegistry registry = newRegistry(crypto);

        assertThatCode(() -> registry.run(null)).doesNotThrowAnyException();
        verify(dataSourceMapper, never()).insert(any());
    }

    /**
     * 让 mock 加密服务原样返回配置，便于断言默认配置内容。
     */
    private void stubPassThroughCrypto() {
        when(crypto.encryptSensitive(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private DataSourceRegistry newRegistry(ConfigCryptoService cryptoService) {
        return new DataSourceRegistry(
                List.of(weiboConnector, baiduConnector),
                dataSourceMapper,
                dataSourceConfig,
                new ObjectMapper(),
                cryptoService);
    }

    private static DataSourceConfig zeroKeyConfig() {
        DataSourceConfig config = new DataSourceConfig();
        config.setEncryptionKey(Base64.getEncoder().encodeToString(new byte[32]));
        return config;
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
