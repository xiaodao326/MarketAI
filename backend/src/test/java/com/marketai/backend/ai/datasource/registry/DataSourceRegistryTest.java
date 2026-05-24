package com.marketai.backend.ai.datasource.registry;

import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.crypto.AesCryptoService;
import com.marketai.backend.ai.datasource.crypto.ConfigSecurityHelper;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.entity.DataSource;
import com.marketai.backend.mapper.DataSourceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("DataSourceRegistry 单元测试")
class DataSourceRegistryTest {

    @Mock private DataSourceMapper mapper;

    private DataSourceConfig defaultsConfig;
    private ConfigSecurityHelper security;

    static class FakeConnector implements DataSourceConnector {
        private final String code;
        FakeConnector(String code) { this.code = code; }
        @Override public String getSourceName() { return code; }
        @Override public String getDisplayName() { return "Fake-" + code; }
        @Override public String getCategory() { return "search"; }
        @Override public List<TrendDataPoint> fetch(String k, LocalDate s, LocalDate e) { return List.of(); }
        @Override public boolean healthCheck() { return true; }
    }

    @BeforeEach
    void setup() {
        defaultsConfig = new DataSourceConfig();
        defaultsConfig.setCollectIntervalHours(6);
        Map<String, Object> baidu = new HashMap<>();
        baidu.put("base_url", "https://index.baidu.com/api");
        baidu.put("bduss_token", "fake-secret");
        defaultsConfig.setSources(Map.of("baidu_index", baidu));

        AesCryptoService crypto = new AesCryptoService();
        ReflectionTestUtils.setField(crypto, "secret", "unit-test-secret-key-32bytes-xxxxx");
        ReflectionTestUtils.invokeMethod(crypto, "init");
        security = new ConfigSecurityHelper(crypto);
    }

    @Test
    @DisplayName("DB 无记录时, 启动会用默认配置插入新数据源, 敏感字段加密")
    void init_insertsMissingSources() {
        when(mapper.selectList(any())).thenReturn(List.of());
        DataSourceRegistry registry = new DataSourceRegistry(
                List.of(new FakeConnector("baidu_index")), mapper, defaultsConfig, security);

        registry.init();

        ArgumentCaptor<DataSource> captor = ArgumentCaptor.forClass(DataSource.class);
        verify(mapper).insert(captor.capture());
        DataSource inserted = captor.getValue();
        assertThat(inserted.getCode()).isEqualTo("baidu_index");
        assertThat(inserted.getName()).isEqualTo("Fake-baidu_index");
        assertThat(inserted.getEnabled()).isTrue();
        assertThat(inserted.getStatus()).isEqualTo("healthy");
        // bduss_token 应被加密
        assertThat((String) inserted.getConfig().get("bduss_token")).startsWith("enc:");
        // 非敏感字段保留原值
        assertThat(inserted.getConfig().get("base_url")).isEqualTo("https://index.baidu.com/api");
    }

    @Test
    @DisplayName("DB 已存在记录时, 不重复插入但合并缺失的默认字段")
    void init_mergesExisting() {
        DataSource existing = DataSource.builder()
                .id(1L).code("baidu_index").name("百度指数").category("search")
                .enabled(true).syncIntervalHours(6).status("healthy")
                .consecutiveFailures(0)
                .config(new HashMap<>())  // 空 config 触发 merge
                .build();
        when(mapper.selectList(any())).thenReturn(List.of(existing));

        DataSourceRegistry registry = new DataSourceRegistry(
                List.of(new FakeConnector("baidu_index")), mapper, defaultsConfig, security);
        registry.init();

        verify(mapper, never()).insert(any(DataSource.class));
        verify(mapper).updateById(any(DataSource.class));
        assertThat(registry.getMeta("baidu_index")).isPresent();
    }

    @Test
    @DisplayName("getConnector / getAllConnectors")
    void lookupApi() {
        when(mapper.selectList(any())).thenReturn(List.of());
        DataSourceRegistry registry = new DataSourceRegistry(
                List.of(new FakeConnector("a"), new FakeConnector("b")), mapper, defaultsConfig, security);
        registry.init();

        assertThat(registry.getConnector("a")).isPresent();
        assertThat(registry.getConnector("missing")).isEmpty();
        assertThat(registry.getAllConnectors()).hasSize(2);
    }
}
