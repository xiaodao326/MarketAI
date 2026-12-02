package com.marketai.backend.ai.datasource.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * robots.txt 合规检查器。
 * <p>
 * 按 host 缓存规则 1 小时；robots.txt 不可达时 WARN 并默认允许，不因合规文件缺失阻断采集。
 * 只解析 {@code User-agent: *} 分组，Allow/Disallow 按最长匹配路径决定结果。
 */
@Slf4j
@Component
public class RobotsTxtChecker {

    private static final long CACHE_TTL_NANOS = TimeUnit.HOURS.toNanos(1);

    private final HttpUtils httpUtils;
    private final ConcurrentHashMap<String, CachedRules> cache = new ConcurrentHashMap<>();

    public RobotsTxtChecker(HttpUtils httpUtils) {
        this.httpUtils = httpUtils;
    }

    /**
     * 判断 URL 是否允许抓取。
     *
     * @param enabled 为 false 时直接允许，不发起任何请求（用于配置关闭 robots 检查）
     */
    public boolean isAllowed(String url, String userAgent, boolean enabled) {
        if (!enabled) {
            return true;
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            log.warn("[RobotsTxt] URL 非法, 默认允许: {}", url);
            return true;
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || host == null) {
            log.warn("[RobotsTxt] 无法解析 host, 默认允许: {}", url);
            return true;
        }

        String rules = loadRules(scheme, host, userAgent);
        if (rules == null) {
            return true; // robots.txt 不可达：默认允许
        }
        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) {
            path = "/";
        }
        return isPathAllowed(rules, path);
    }

    /** 按 host 缓存 robots.txt 内容（抓取失败也缓存，避免重复请求） */
    private String loadRules(String scheme, String host, String userAgent) {
        long now = System.nanoTime();
        CachedRules cached = cache.get(host);
        if (cached != null && !cached.isExpired(now)) {
            return cached.rules();
        }

        String robotsUrl = scheme + "://" + host + "/robots.txt";
        String rules;
        try {
            Map<String, String> headers = userAgent == null || userAgent.isBlank()
                    ? Map.of() : Map.of("User-Agent", userAgent);
            rules = httpUtils.get(robotsUrl, headers);
        } catch (RuntimeException e) {
            log.warn("[RobotsTxt] 获取失败, 默认允许: url={}, error={}", robotsUrl, e.getMessage());
            rules = null;
        }
        cache.put(host, new CachedRules(rules, now));
        return rules;
    }

    private static boolean isPathAllowed(String robotsTxt, String path) {
        int bestMatchLength = -1;
        boolean bestAllow = true;
        boolean inStarGroup = false;
        boolean collectingAgents = false;

        for (String rawLine : robotsTxt.split("\\R")) {
            String line = rawLine;
            int comment = line.indexOf('#');
            if (comment >= 0) {
                line = line.substring(0, comment);
            }
            line = line.trim();
            if (line.isEmpty()) {
                inStarGroup = false;
                collectingAgents = false;
                continue;
            }
            String lower = line.toLowerCase(Locale.ROOT);
            if (lower.startsWith("user-agent:")) {
                String agent = line.substring("user-agent:".length()).trim();
                if (!collectingAgents) {
                    // 新的分组开始
                    collectingAgents = true;
                    inStarGroup = false;
                }
                if ("*".equals(agent)) {
                    inStarGroup = true;
                }
            } else if (lower.startsWith("allow:") || lower.startsWith("disallow:")) {
                collectingAgents = false;
                if (!inStarGroup) {
                    continue;
                }
                boolean allow = lower.startsWith("allow:");
                String rulePath = line.substring(line.indexOf(':') + 1).trim();
                if (rulePath.isEmpty()) {
                    continue;
                }
                if (path.startsWith(rulePath)) {
                    int length = rulePath.length();
                    // 最长匹配胜出；长度相同时 Allow 优先
                    if (length > bestMatchLength || (length == bestMatchLength && allow)) {
                        bestMatchLength = length;
                        bestAllow = allow;
                    }
                }
            }
        }
        return bestMatchLength < 0 || bestAllow;
    }

    private record CachedRules(String rules, long fetchedAtNanos) {
        boolean isExpired(long now) {
            return now - fetchedAtNanos >= CACHE_TTL_NANOS;
        }
    }
}
