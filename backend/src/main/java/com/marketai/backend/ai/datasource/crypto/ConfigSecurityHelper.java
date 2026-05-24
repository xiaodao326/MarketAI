package com.marketai.backend.ai.datasource.crypto;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 数据源配置 Map 中敏感字段的批量处理
 * 规则: key 以 _key / _token / _secret / _password 结尾的字段视为敏感
 */
@Component
@RequiredArgsConstructor
public class ConfigSecurityHelper {

    private static final Set<String> SUFFIXES = Set.of("_key", "_token", "_secret", "_password");

    private final AesCryptoService crypto;

    public boolean isSensitive(String key) {
        if (key == null) return false;
        String lower = key.toLowerCase();
        for (String suf : SUFFIXES) if (lower.endsWith(suf)) return true;
        return false;
    }

    /** 单值加密快捷方法 */
    public String encryptValue(String value) {
        return crypto.encrypt(value);
    }

    /** 加密所有敏感字段, 非敏感字段保留原值; 返回新 Map */
    public Map<String, Object> encryptSensitive(Map<String, Object> config) {
        if (config == null || config.isEmpty()) return config;
        Map<String, Object> out = new LinkedHashMap<>(config.size());
        for (Map.Entry<String, Object> e : config.entrySet()) {
            if (isSensitive(e.getKey()) && e.getValue() instanceof String s && !s.isEmpty()) {
                out.put(e.getKey(), crypto.encrypt(s));
            } else {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    /** 解密所有敏感字段, 供 Connector 实际调用时使用 */
    public Map<String, Object> decryptSensitive(Map<String, Object> config) {
        if (config == null || config.isEmpty()) return config;
        Map<String, Object> out = new LinkedHashMap<>(config.size());
        for (Map.Entry<String, Object> e : config.entrySet()) {
            if (isSensitive(e.getKey()) && e.getValue() instanceof String s) {
                out.put(e.getKey(), crypto.decrypt(s));
            } else {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    /** 脱敏: 敏感字段显示前 4 位 + ****; 用于 API 返回 */
    public Map<String, Object> maskSensitive(Map<String, Object> config) {
        if (config == null || config.isEmpty()) return new HashMap<>();
        Map<String, Object> out = new LinkedHashMap<>(config.size());
        for (Map.Entry<String, Object> e : config.entrySet()) {
            if (isSensitive(e.getKey()) && e.getValue() instanceof String s) {
                out.put(e.getKey(), crypto.mask(s));
            } else {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }
}
