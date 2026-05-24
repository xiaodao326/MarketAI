package com.marketai.backend.ai.datasource.crypto;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * AES-256-GCM 加解密
 * - 主密钥从配置 marketai.crypto.secret 读取 (生产用环境变量), 通过 SHA-256 衍生 32 字节 key
 * - 每次加密生成随机 12 字节 IV, 与密文拼接后 Base64 输出: base64(IV || ciphertext+tag)
 * - 解密失败抛 RuntimeException, 调用方需感知 (避免静默返回错误明文)
 * - 设计目标: 数据源 API Key 等中等敏感配置, 不替代专业 KMS
 */
@Slf4j
@Component
public class AesCryptoService {

    private static final String ALGORITHM = "AES";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    /** 加密结果前缀, 用于幂等判断: 已加密的字符串不重复加密 */
    private static final String ENC_PREFIX = "enc:";

    @Value("${marketai.crypto.secret:marketai-dev-crypto-secret-32bytes!}")
    private String secret;

    private SecretKey key;
    private final SecureRandom random = new SecureRandom();

    @PostConstruct
    void init() {
        try {
            // SHA-256 衍生固定 32 字节, 适配任意长度输入密钥
            byte[] derived = MessageDigest.getInstance("SHA-256")
                    .digest(secret.getBytes(StandardCharsets.UTF_8));
            this.key = new SecretKeySpec(derived, ALGORITHM);
            if ("marketai-dev-crypto-secret-32bytes!".equals(secret)) {
                log.warn("[加密] 使用默认开发密钥, 生产环境请设置环境变量 MARKETAI_CRYPTO_KEY");
            }
        } catch (Exception e) {
            throw new IllegalStateException("AES 密钥初始化失败", e);
        }
    }

    /** 加密明文, 返回 "enc:" + Base64(IV||ciphertext) */
    public String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) return plaintext;
        if (isEncrypted(plaintext)) return plaintext; // 幂等: 不重复加密
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] cipherText = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + cipherText.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(cipherText, 0, out, iv.length, cipherText.length);
            return ENC_PREFIX + Base64.getEncoder().encodeToString(out);
        } catch (Exception e) {
            throw new RuntimeException("加密失败", e);
        }
    }

    /** 解密 "enc:" 前缀的密文; 非加密字符串原样返回 (兼容历史明文) */
    public String decrypt(String ciphertext) {
        if (ciphertext == null || ciphertext.isEmpty()) return ciphertext;
        if (!isEncrypted(ciphertext)) return ciphertext;
        try {
            byte[] all = Base64.getDecoder().decode(ciphertext.substring(ENC_PREFIX.length()));
            byte[] iv = new byte[IV_LENGTH];
            byte[] cipherText = new byte[all.length - IV_LENGTH];
            System.arraycopy(all, 0, iv, 0, IV_LENGTH);
            System.arraycopy(all, IV_LENGTH, cipherText, 0, cipherText.length);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new RuntimeException("解密失败 (密钥不匹配或数据损坏)", e);
        }
    }

    public boolean isEncrypted(String s) {
        return s != null && s.startsWith(ENC_PREFIX);
    }

    /**
     * 脱敏: 显示前 4 位 + ****
     * - null / 空字符串 -> 原样返回
     * - 长度 <= 4 -> 整串 ****
     * - 加密形式 -> 先解密再脱敏
     */
    public String mask(String value) {
        if (value == null || value.isEmpty()) return value;
        String plain = isEncrypted(value) ? safeDecrypt(value) : value;
        if (plain.length() <= 4) return "****";
        return plain.substring(0, 4) + "****";
    }

    private String safeDecrypt(String s) {
        try {
            return decrypt(s);
        } catch (Exception e) {
            return "";
        }
    }
}
