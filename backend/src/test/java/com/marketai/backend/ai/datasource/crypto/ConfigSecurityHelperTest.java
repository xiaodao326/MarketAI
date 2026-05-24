package com.marketai.backend.ai.datasource.crypto;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("ConfigSecurityHelper 单元测试")
class ConfigSecurityHelperTest {

    private ConfigSecurityHelper helper;
    private AesCryptoService crypto;

    @BeforeEach
    void setup() {
        crypto = new AesCryptoService();
        ReflectionTestUtils.setField(crypto, "secret", "unit-test-secret-key-32bytes-xxxxx");
        crypto.init();
        helper = new ConfigSecurityHelper(crypto);
    }

    @Test
    void isSensitive_recognizesSuffixes() {
        assertThat(helper.isSensitive("api_key")).isTrue();
        assertThat(helper.isSensitive("bearer_token")).isTrue();
        assertThat(helper.isSensitive("client_secret")).isTrue();
        assertThat(helper.isSensitive("user_password")).isTrue();
        assertThat(helper.isSensitive("base_url")).isFalse();
        assertThat(helper.isSensitive(null)).isFalse();
    }

    @Test
    @DisplayName("encrypt/decrypt 仅作用于敏感字段")
    void encryptDecrypt_onlySensitive() {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("base_url", "https://api.example.com");
        in.put("api_key", "sk-secret-12345");
        in.put("retries", 3);

        Map<String, Object> enc = helper.encryptSensitive(in);
        assertThat(enc.get("base_url")).isEqualTo("https://api.example.com");
        assertThat((String) enc.get("api_key")).startsWith("enc:");
        assertThat(enc.get("retries")).isEqualTo(3);

        Map<String, Object> dec = helper.decryptSensitive(enc);
        assertThat(dec.get("api_key")).isEqualTo("sk-secret-12345");
    }

    @Test
    @DisplayName("脱敏: 敏感字段显示前 4 位 + ****")
    void mask_sensitiveFieldsOnly() {
        Map<String, Object> enc = helper.encryptSensitive(Map.of(
                "api_key", "sk-supersecret-9876",
                "base_url", "https://api.example.com"
        ));
        Map<String, Object> masked = helper.maskSensitive(enc);
        assertThat(masked.get("api_key")).isEqualTo("sk-s****");
        assertThat(masked.get("base_url")).isEqualTo("https://api.example.com");
    }

    @Test
    @DisplayName("空 Map / null 安全返回")
    void handlesEmptyAndNull() {
        assertThat(helper.encryptSensitive(null)).isNull();
        assertThat(helper.encryptSensitive(Map.of())).isEmpty();
        assertThat(helper.maskSensitive(null)).isEmpty();
    }
}
