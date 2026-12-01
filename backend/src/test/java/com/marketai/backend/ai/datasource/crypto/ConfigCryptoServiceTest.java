package com.marketai.backend.ai.datasource.crypto;

import com.marketai.backend.ai.datasource.registry.DataSourceConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("数据源配置加密服务单元测试")
class ConfigCryptoServiceTest {

    private ConfigCryptoService newService(String key) {
        DataSourceConfig cfg = new DataSourceConfig();
        cfg.setEncryptionKey(key);
        return new ConfigCryptoService(cfg, new MockEnvironment());
    }

    private static String zeroKey() {
        return Base64.getEncoder().encodeToString(new byte[32]);
    }

    @Test
    @DisplayName("加密后带 enc:v1: 前缀，且能解密回原文")
    void shouldEncryptAndDecrypt() {
        ConfigCryptoService svc = newService(zeroKey());
        String cipher = svc.encrypt("sk-1234567890");
        assertThat(cipher).startsWith("enc:v1:");
        assertThat(cipher).doesNotContain("sk-1234567890");
        assertThat(svc.decrypt(cipher)).isEqualTo("sk-1234567890");
    }

    @Test
    @DisplayName("相同明文每次加密结果不同（随机 IV）")
    void shouldUseRandomIv() {
        ConfigCryptoService svc = newService(zeroKey());
        assertThat(svc.encrypt("same")).isNotEqualTo(svc.encrypt("same"));
    }

    @Test
    @DisplayName("非加密格式的值原样返回")
    void shouldReturnPlaintextAsIs() {
        ConfigCryptoService svc = newService(zeroKey());
        assertThat(svc.decrypt("plain")).isEqualTo("plain");
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("仅加密嵌套结构中的敏感字段")
    void shouldEncryptNestedSensitiveFieldsOnly() {
        ConfigCryptoService svc = newService(zeroKey());
        Map<String, Object> input = Map.of(
                "base_url", "https://example.com",
                "auth", Map.of("api_key", "secret-1", "region", "cn"),
                "list", List.of(Map.of("password", "p@ss"))
        );
        Map<String, Object> encrypted = svc.encryptSensitive(input);
        assertThat((String) encrypted.get("base_url")).isEqualTo("https://example.com");
        Map<String, Object> auth = (Map<String, Object>) encrypted.get("auth");
        assertThat((String) auth.get("api_key")).startsWith("enc:v1:");
        assertThat((String) auth.get("region")).isEqualTo("cn");
    }

    @Test
    @DisplayName("敏感字段脱敏：长值保留前 4 位，短值为全星号，空串原样")
    void shouldMaskSecrets() {
        ConfigCryptoService svc = newService(zeroKey());
        Map<String, Object> input = Map.of("api_key", "abcdefgh", "password", "1234", "empty", "");
        Map<String, Object> masked = svc.maskSensitive(input);
        assertThat(masked.get("api_key")).isEqualTo("abcd****");
        assertThat(masked.get("password")).isEqualTo("****");
        assertThat(masked.get("empty")).isEqualTo("");
    }

    @Test
    @DisplayName("无法解密的敏感值脱敏为全星号")
    void shouldMaskUndecryptableAsStars() {
        ConfigCryptoService svc = newService(zeroKey());
        assertThat(svc.maskSensitive(Map.of("api_key", "enc:v1:not-valid"))).containsEntry("api_key", "****");
    }

    @Test
    @DisplayName("密钥长度不是 32 字节时拒绝")
    void shouldRejectInvalidKeyLength() {
        assertThatThrownBy(() -> newService(Base64.getEncoder().encodeToString(new byte[16])))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("生产环境缺少密钥时启动失败")
    void shouldFailInProdWithoutKey() {
        DataSourceConfig cfg = new DataSourceConfig();
        cfg.setEncryptionKey("");
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        assertThatThrownBy(() -> new ConfigCryptoService(cfg, env))
                .isInstanceOf(IllegalStateException.class);
    }
}
