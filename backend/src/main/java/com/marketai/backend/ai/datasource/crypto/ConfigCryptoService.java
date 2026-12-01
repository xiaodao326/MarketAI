package com.marketai.backend.ai.datasource.crypto;

import com.marketai.backend.ai.datasource.registry.DataSourceConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/**
 * 数据源敏感配置加密服务 — AES-256-GCM。
 *
 * <p>加密结果格式为 {@code enc:v1:} + Base64(IV ‖ 密文)，其中 IV 为 12 字节随机值，
 * 认证标签 128 位。非加密格式的字符串在解密时原样返回。</p>
 *
 * <p>生产环境必须通过 {@code marketai.datasource.encryption-key} 提供 Base64 编码的
 * 32 字节密钥；非生产环境缺省时使用固定的开发密钥，并打印 WARN 日志。</p>
 */
@Slf4j
@Service
public class ConfigCryptoService {

    /** 加密算法。 */
    private static final String ALGORITHM = "AES/GCM/NoPadding";

    /** GCM IV 长度（字节）。 */
    private static final int IV_LENGTH = 12;

    /** 认证标签长度（位）。 */
    private static final int TAG_BITS = 128;

    /** 密文前缀，用于识别已加密的值。 */
    private static final String PREFIX = "enc:v1:";

    /** 敏感配置键正则：命中 api_key / access_key / secret / token / password 等。 */
    private static final Pattern SENSITIVE_KEY_PATTERN =
            Pattern.compile("(?i).*(api[_-]?key|access[_-]?key|secret|token|password).*");

    /** 脱敏占位符。 */
    private static final String MASK = "****";

    /** 开发环境默认密钥种子（仅用于本地开发，绝不可用于生产）。 */
    private static final String DEV_KEY_SEED = "marketai-dev-only";

    /** AES-256 密钥长度（字节）。 */
    private static final int KEY_LENGTH = 32;

    private final SecretKeySpec keySpec;
    private final SecureRandom secureRandom = new SecureRandom();

    public ConfigCryptoService(DataSourceConfig config, Environment environment) {
        this.keySpec = resolveKey(config.getEncryptionKey(), environment);
    }

    /**
     * 加密明文；空值原样返回。
     */
    public String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            return plaintext;
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

            byte[] combined = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ciphertext, 0, combined, iv.length, ciphertext.length);
            return PREFIX + Base64.getEncoder().encodeToString(combined);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("配置加密失败", e);
        }
    }

    /**
     * 解密 {@code enc:v1:} 前缀的值；非加密格式原样返回。
     *
     * @throws IllegalArgumentException 密文损坏或与当前密钥不匹配
     */
    public String decrypt(String value) {
        if (value == null || !value.startsWith(PREFIX)) {
            return value;
        }
        try {
            byte[] combined = Base64.getDecoder().decode(value.substring(PREFIX.length()));
            if (combined.length <= IV_LENGTH) {
                throw new IllegalArgumentException("密文长度不足");
            }
            byte[] iv = Arrays.copyOfRange(combined, 0, IV_LENGTH);
            byte[] ciphertext = Arrays.copyOfRange(combined, IV_LENGTH, combined.length);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, keySpec, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalArgumentException("配置解密失败", e);
        }
    }

    /**
     * 递归加密 Map/List 中的敏感字符串字段；空串不加密。
     */
    public Map<String, Object> encryptSensitive(Map<String, Object> config) {
        return transformMap(config,
                (key, value) -> isSensitiveKey(key) && !value.isEmpty() ? encrypt(value) : value);
    }

    /**
     * 递归解密 Map/List 中的敏感字符串字段。
     */
    public Map<String, Object> decryptSensitive(Map<String, Object> config) {
        return transformMap(config,
                (key, value) -> isSensitiveKey(key) && !value.isEmpty() ? decrypt(value) : value);
    }

    /**
     * 递归脱敏 Map/List 中的敏感字符串字段；解密失败一律显示为 {@code ****}，不泄露密文。
     */
    public Map<String, Object> maskSensitive(Map<String, Object> config) {
        return transformMap(config,
                (key, value) -> isSensitiveKey(key) && !value.isEmpty() ? maskValue(value) : value);
    }

    /**
     * 判断配置键是否属于敏感字段（api_key / access_key / secret / token / password）。
     */
    public static boolean isSensitiveKey(String key) {
        return key != null && SENSITIVE_KEY_PATTERN.matcher(key).matches();
    }

    /**
     * 解析 AES-256 密钥：为空时生产环境直接失败，非生产环境使用开发密钥。
     */
    private static SecretKeySpec resolveKey(String encodedKey, Environment environment) {
        if (encodedKey == null || encodedKey.isBlank()) {
            if (environment.matchesProfiles("prod")) {
                throw new IllegalStateException(
                        "生产环境缺少数据源加密密钥，请配置 marketai.datasource.encryption-key");
            }
            log.warn("未配置数据源加密密钥，使用开发环境默认密钥，仅限本地开发使用");
            return new SecretKeySpec(sha256(DEV_KEY_SEED), "AES");
        }

        byte[] keyBytes = Base64.getDecoder().decode(encodedKey);
        if (keyBytes.length != KEY_LENGTH) {
            throw new IllegalArgumentException(
                    "数据源加密密钥必须是 Base64 编码的 32 字节，实际为 " + keyBytes.length + " 字节");
        }
        return new SecretKeySpec(keyBytes, "AES");
    }

    /**
     * 计算 SHA-256 摘要，用作开发环境密钥。
     */
    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前 JDK 不支持 SHA-256", e);
        }
    }

    /**
     * 按敏感键脱敏：空串原样返回；长度不超过 4 返回全星号；否则保留前 4 位。
     */
    private String maskValue(String value) {
        String plaintext;
        try {
            plaintext = decrypt(value);
        } catch (RuntimeException e) {
            // 解密失败（如旧明文或密文损坏）时仅显示星号，避免泄露原始值
            return MASK;
        }
        if (plaintext == null || plaintext.isEmpty()) {
            return "";
        }
        if (plaintext.length() <= 4) {
            return MASK;
        }
        return plaintext.substring(0, 4) + MASK;
    }

    /**
     * 复制并递归转换 Map 中的字符串值。
     */
    private Map<String, Object> transformMap(Map<?, ?> input, BiFunction<String, String, String> transformer) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (input == null) {
            return result;
        }
        for (Map.Entry<?, ?> entry : input.entrySet()) {
            String key = String.valueOf(entry.getKey());
            result.put(key, transformValue(key, entry.getValue(), transformer));
        }
        return result;
    }

    /**
     * 转换单个值：字符串交给转换函数，Map/List 递归处理，其他类型原样保留。
     */
    private Object transformValue(String key, Object value, BiFunction<String, String, String> transformer) {
        if (value instanceof String str) {
            return transformer.apply(key, str);
        }
        if (value instanceof Map<?, ?> map) {
            return transformMap(map, transformer);
        }
        if (value instanceof List<?> list) {
            return transformList(list, transformer);
        }
        return value;
    }

    /**
     * 递归转换 List 中的元素；列表内的字符串没有键名，不做敏感判定。
     */
    private List<Object> transformList(List<?> input, BiFunction<String, String, String> transformer) {
        List<Object> result = new ArrayList<>(input.size());
        for (Object value : input) {
            result.add(transformValue(null, value, transformer));
        }
        return result;
    }
}
