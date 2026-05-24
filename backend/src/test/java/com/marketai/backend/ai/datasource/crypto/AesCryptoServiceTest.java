package com.marketai.backend.ai.datasource.crypto;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("AesCryptoService 单元测试")
class AesCryptoServiceTest {

    private AesCryptoService crypto;

    @BeforeEach
    void setup() {
        crypto = new AesCryptoService();
        ReflectionTestUtils.setField(crypto, "secret", "unit-test-secret-key-32bytes-xxxxx");
        crypto.init();
    }

    @Test
    @DisplayName("加密 -> 解密 应能还原明文")
    void encryptDecrypt_roundtrip() {
        String plain = "sk-1234567890abcdef";
        String enc = crypto.encrypt(plain);
        assertThat(enc).startsWith("enc:").isNotEqualTo(plain);
        assertThat(crypto.decrypt(enc)).isEqualTo(plain);
    }

    @Test
    @DisplayName("相同明文两次加密 IV 不同, 密文不应相同")
    void encrypt_nonDeterministic() {
        String plain = "same-input";
        assertThat(crypto.encrypt(plain)).isNotEqualTo(crypto.encrypt(plain));
    }

    @Test
    @DisplayName("已加密字符串不重复加密")
    void encrypt_idempotent() {
        String once = crypto.encrypt("foo");
        String twice = crypto.encrypt(once);
        assertThat(twice).isEqualTo(once);
    }

    @Test
    @DisplayName("解密非加密字符串原样返回 (兼容历史明文)")
    void decrypt_passthrough_forPlain() {
        assertThat(crypto.decrypt("plaintext")).isEqualTo("plaintext");
    }

    @Test
    @DisplayName("null / 空字符串 直接返回")
    void encryptDecrypt_handlesNullEmpty() {
        assertThat(crypto.encrypt(null)).isNull();
        assertThat(crypto.encrypt("")).isEqualTo("");
        assertThat(crypto.decrypt(null)).isNull();
    }

    @Test
    @DisplayName("脱敏: 长度>4 显示前 4 位 + ****")
    void mask_long() {
        assertThat(crypto.mask("sk-1234567890")).isEqualTo("sk-1****");
    }

    @Test
    @DisplayName("脱敏: 长度<=4 整串 ****")
    void mask_short() {
        assertThat(crypto.mask("abcd")).isEqualTo("****");
        assertThat(crypto.mask("ab")).isEqualTo("****");
    }

    @Test
    @DisplayName("脱敏: 自动解密 enc: 前缀的值")
    void mask_decryptsBeforeMask() {
        String enc = crypto.encrypt("sk-livesecret-789");
        assertThat(crypto.mask(enc)).isEqualTo("sk-l****");
    }

    @Test
    @DisplayName("不同密钥无法解密")
    void decrypt_withWrongKey_throws() {
        String enc = crypto.encrypt("hello");
        AesCryptoService other = new AesCryptoService();
        ReflectionTestUtils.setField(other, "secret", "totally-different-key-for-32-byteszz");
        other.init();
        assertThatThrownBy(() -> other.decrypt(enc))
                .isInstanceOf(RuntimeException.class);
    }
}
