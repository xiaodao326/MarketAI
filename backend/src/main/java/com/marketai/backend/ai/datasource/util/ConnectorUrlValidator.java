package com.marketai.backend.ai.datasource.util;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;

import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 数据源连接器出站 URL 安全校验器（防 SSRF）。
 *
 * <p>强制规则：</p>
 * <ul>
 *   <li>仅允许 {@code https} 协议</li>
 *   <li>禁止包含 userinfo（如 {@code https://allowed.com@evil.com}）</li>
 *   <li>禁止 IPv4 / IPv6 字面量地址与 localhost / 内网主机名</li>
 *   <li>Host 必须命中对应数据源的官方域名白名单（精确匹配或子域匹配）</li>
 * </ul>
 */
public final class ConnectorUrlValidator {

    private static final Pattern IPV4_PATTERN =
            Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");

    /** 各数据源允许访问的官方域名白名单（均为小写） */
    private static final Map<String, Set<String>> ALLOWED_DOMAINS = Map.of(
            "google_trends", Set.of("trends.google.com", "serpapi.com", "suggestqueries.google.com"),
            "reddit", Set.of("reddit.com", "www.reddit.com", "oauth.reddit.com", "arctic-shift.photon-reddit.com"),
            "twitter", Set.of("api.twitter.com", "api.x.com"),
            "g2", Set.of("data.g2.com"),
            "baidu_index", Set.of("index.baidu.com", "www.baidu.com", "top.baidu.com", "suggestion.baidu.com"),
            "weibo", Set.of("weibo.com", "raw.githubusercontent.com"),
            "zhihu", Set.of("www.zhihu.com", "api.zhihu.com", "raw.githubusercontent.com"),
            "app_store", Set.of("itunes.apple.com"),
            "newsnow", Set.of("newsnow.busiyi.world")
    );

    private ConnectorUrlValidator() {
    }

    /** 判断配置键名是否表示 URL 目标地址 */
    public static boolean isUrlConfigKey(String key) {
        if (key == null) {
            return false;
        }
        String lower = key.toLowerCase(Locale.ROOT);
        return lower.equals("url") || lower.endsWith("_url") || lower.endsWith("-url");
    }

    /**
     * 校验配置 Map 中所有非空 URL 配置项是否符合指定数据源的域名白名单。
     * 违规时抛出 {@link BusinessException}（错误码 6003）。
     */
    public static void validateConfigUrls(String sourceCode, Map<String, Object> config) {
        if (config == null || config.isEmpty()) {
            return;
        }
        for (Map.Entry<String, Object> entry : config.entrySet()) {
            if (!isUrlConfigKey(entry.getKey()) || entry.getValue() == null) {
                continue;
            }
            String url = String.valueOf(entry.getValue()).trim();
            if (url.isEmpty()) {
                continue;
            }
            try {
                requireSafeUrl(sourceCode, url);
            } catch (IllegalArgumentException e) {
                throw new BusinessException(ResultCode.DATASOURCE_CONFIG_INVALID.getCode(),
                        "配置项 " + entry.getKey() + " 不合法: " + e.getMessage());
            }
        }
    }

    /**
     * 校验单个出站 URL 是否满足 HTTPS + 非 IP 字面量 + 数据源官方域名白名单。
     *
     * @return 规范化去除首尾空白后的 URL
     * @throws IllegalArgumentException URL 非法或不在允许域名白名单内
     */
    public static String requireSafeUrl(String sourceCode, String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new IllegalArgumentException("URL 不能为空");
        }
        String trimmed = rawUrl.trim();
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("URL 格式无效");
        }

        String scheme = uri.getScheme();
        if (scheme == null || !"https".equalsIgnoreCase(scheme)) {
            throw new IllegalArgumentException("仅允许 HTTPS 协议");
        }
        if (uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("禁止在 URL 中包含用户信息");
        }

        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("URL 缺少合法主机名");
        }
        String lowerHost = host.toLowerCase(Locale.ROOT);
        if (isIpOrLocalHost(lowerHost)) {
            throw new IllegalArgumentException("禁止访问本地或 IP 字面量地址: " + lowerHost);
        }

        Set<String> allowed = sourceCode == null ? null : ALLOWED_DOMAINS.get(sourceCode.toLowerCase(Locale.ROOT));
        if (allowed == null || allowed.isEmpty()) {
            throw new IllegalArgumentException("数据源 " + sourceCode + " 未配置允许访问的域名白名单");
        }
        if (!matchesAllowedDomain(lowerHost, allowed)) {
            throw new IllegalArgumentException("主机 " + lowerHost + " 不在数据源 " + sourceCode + " 允许的域名白名单中");
        }
        return trimmed;
    }

    private static boolean isIpOrLocalHost(String host) {
        if (host.equals("localhost") || host.endsWith(".localhost")
                || host.endsWith(".local") || host.endsWith(".internal")) {
            return true;
        }
        // IPv6 字面量 (含方括号或冒号) 或 IPv4 字面量
        if (host.contains(":") || host.startsWith("[") || host.endsWith("]")) {
            return true;
        }
        return IPV4_PATTERN.matcher(host).matches();
    }

    private static boolean matchesAllowedDomain(String host, Set<String> allowedDomains) {
        for (String domain : allowedDomains) {
            if (host.equals(domain) || host.endsWith("." + domain)) {
                return true;
            }
        }
        return false;
    }
}
