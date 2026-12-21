package com.marketai.backend.ai.datasource.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.dto.ProjectFetchResult;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.util.DataSourceHttpException;
import com.marketai.backend.ai.datasource.util.HttpUtils;
import com.marketai.backend.ai.datasource.util.RobotsTxtChecker;
import com.marketai.backend.ai.datasource.util.SourceRateLimiter;
import com.marketai.backend.entity.Project;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 微博热搜连接器（真实接口）。
 * <p>
 * 数据来源：{@code GET https://weibo.com/ajax/side/hotSearch}，响应中的 {@code data.realtime[]}
 * 为当前热搜榜。每个项目只请求一次热榜，再匹配项目所有关键词；每个关键词固定输出
 * {@code social_mentions}（热度值 num）与 {@code social_rank}（排名）两个点，未上榜记 0。
 * <p>
 * {@code trend_data} 是日粒度，这里取的是当日首次采集的快照。
 */
@Slf4j
@Component
public class WeiboHotConnector implements DataSourceConnector {

    private static final String DEFAULT_BASE_URL = "https://weibo.com";
    private static final String HOT_SEARCH_PATH = "/ajax/side/hotSearch";
    private static final String DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final int DEFAULT_RATE_LIMIT_PER_MINUTE = 10;

    private static final String METRIC_MENTIONS = "social_mentions";
    private static final String METRIC_RANK = "social_rank";
    /** robots 禁止或接口 403 时的通用降级原因（不含 URL 等敏感信息） */
    private static final String DEGRADED_REASON = "robots/403";

    private final HttpUtils httpUtils;
    private final SourceRateLimiter rateLimiter;
    private final RobotsTxtChecker robotsTxtChecker;

    public WeiboHotConnector(HttpUtils httpUtils,
                             SourceRateLimiter rateLimiter,
                             RobotsTxtChecker robotsTxtChecker) {
        this.httpUtils = httpUtils;
        this.rateLimiter = rateLimiter;
        this.robotsTxtChecker = robotsTxtChecker;
    }

    @Override
    public String getSourceName() {
        return "weibo";
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate) {
        return fetch(keyword, startDate, endDate, Map.of());
    }

    /**
     * 单关键词采集，供单元测试与手动调用。项目级采集请使用 {@link #fetchForProject}。
     */
    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate,
                                      Map<String, Object> config) {
        if (keyword == null || keyword.isBlank()) {
            return List.of();
        }
        return fetchPoints(List.of(keyword), config);
    }

    /**
     * 项目级采集：每个项目只请求一次热榜，然后匹配所有非空关键词，
     * 避免 rate_limit_per_minute 被关键词数量放大。
     */
    @Override
    public List<TrendDataPoint> fetchForProject(Project project, LocalDate startDate, LocalDate endDate,
                                                Map<String, Object> config) {
        return fetchForProjectResult(project, startDate, endDate, config).getPoints();
    }

    /**
     * 项目级采集（带降级信息）：robots 禁止或 403 时返回空的降级结果，
     * 让采集器记为 partial/failed 而不是 success。
     */
    @Override
    public ProjectFetchResult fetchForProjectResult(Project project, LocalDate startDate, LocalDate endDate,
                                                    Map<String, Object> config) {
        if (project == null || project.getKeywords() == null) {
            return new ProjectFetchResult(List.of(), 0, null);
        }
        List<String> keywords = project.getKeywords().stream()
                .filter(keyword -> keyword != null && !keyword.isBlank())
                .toList();
        if (keywords.isEmpty()) {
            return new ProjectFetchResult(List.of(), 0, null);
        }
        return fetchPointsResult(keywords, config);
    }

    @Override
    public boolean healthCheck() {
        return healthCheck(Map.of());
    }

    @Override
    public boolean healthCheck(Map<String, Object> config) {
        String url = resolveBaseUrl(config) + HOT_SEARCH_PATH;
        String userAgent = resolveUserAgent(config);
        try {
            if (!robotsTxtChecker.isAllowed(url, userAgent, resolveRespectRobots(config))) {
                log.warn("[微博热搜] robots.txt 禁止抓取, 健康检查判为不健康: url={}", url);
                return false;
            }
            // 健康检查也是一次真实逻辑请求, 同样占用限流令牌
            rateLimiter.acquire(getSourceName(), resolveRateLimit(config));
            JsonNode root = httpUtils.getJson(url, buildHeaders(userAgent));
            return root.path("data").path("realtime").isArray();
        } catch (RuntimeException e) {
            // 403/网络/结构异常统一视为不健康, 不向上抛
            log.warn("[微博热搜] 健康检查失败: {}", e.getMessage());
            return false;
        }
    }

    private List<TrendDataPoint> fetchPoints(List<String> keywords, Map<String, Object> config) {
        return fetchPointsResult(keywords, config).getPoints();
    }

    /**
     * 一次热榜请求 + 关键词匹配，是所有采集入口的公共实现。
     * robots 禁止或接口 403 时返回降级结果，网络/5xx/429 仍向上抛出由采集器重试。
     */
    private ProjectFetchResult fetchPointsResult(List<String> keywords, Map<String, Object> config) {
        String url = resolveBaseUrl(config) + HOT_SEARCH_PATH;
        String userAgent = resolveUserAgent(config);
        if (!robotsTxtChecker.isAllowed(url, userAgent, resolveRespectRobots(config))) {
            log.warn("[微博热搜] robots.txt 禁止抓取, 跳过本次采集: url={}", url);
            return new ProjectFetchResult(List.of(), 1, DEGRADED_REASON);
        }

        rateLimiter.acquire(getSourceName(), resolveRateLimit(config));

        JsonNode root;
        try {
            root = httpUtils.getJson(url, buildHeaders(userAgent));
        } catch (DataSourceHttpException e) {
            // 微博接口可能要求 Cookie/签名, 403 视为本次采集降级, 不触发采集器整体重试
            if (e.getStatusCode() == 403) {
                log.warn("[微博热搜] 接口返回 403, 本次采集降级为空: {}", e.getMessage());
                return new ProjectFetchResult(List.of(), 1, DEGRADED_REASON);
            }
            throw e;
        }

        JsonNode realtime = root.path("data").path("realtime");
        if (!realtime.isArray()) {
            throw new DataSourceHttpException(-1, "微博热搜响应结构异常");
        }

        List<TrendDataPoint> points = new ArrayList<>(keywords.size() * 2);
        for (String keyword : keywords) {
            JsonNode matched = match(realtime, keyword);
            // 未命中时仍输出两个 0 值点, 保证日趋势连续、缺口语义明确
            long mentions = matched == null ? 0 : matched.path("num").asLong(0);
            long rank = matched == null ? 0 : resolveRank(matched);
            points.add(buildPoint(keyword, METRIC_MENTIONS, mentions, matched));
            points.add(buildPoint(keyword, METRIC_RANK, rank, matched));
        }
        return new ProjectFetchResult(points, 0, null);
    }

    /**
     * 在热榜中匹配关键词（忽略大小写）：取 num 最大的条目；num 相同时取排名更好（数值更小）的条目。
     */
    private static JsonNode match(JsonNode realtime, String keyword) {
        JsonNode best = null;
        long bestNum = 0;
        long bestRank = 0;
        String needle = keyword.toLowerCase(Locale.ROOT);
        for (JsonNode item : realtime) {
            String word = item.path("word").asText("");
            if (!word.toLowerCase(Locale.ROOT).contains(needle)) {
                continue;
            }
            long num = item.path("num").asLong(0);
            long rank = resolveRank(item);
            if (best == null || num > bestNum || (num == bestNum && isBetterRank(rank, bestRank))) {
                best = item;
                bestNum = num;
                bestRank = rank;
            }
        }
        return best;
    }

    /** 排名优先取 rank，缺失或为 0 时回退到 realpos */
    private static long resolveRank(JsonNode item) {
        long rank = item.path("rank").asLong(0);
        if (rank > 0) {
            return rank;
        }
        long realpos = item.path("realpos").asLong(0);
        return Math.max(realpos, 0);
    }

    private static boolean isBetterRank(long rank, long current) {
        if (rank <= 0) {
            return false;
        }
        return current <= 0 || rank < current;
    }

    private TrendDataPoint buildPoint(String keyword, String metricType, long value, JsonNode matched) {
        return TrendDataPoint.builder()
                .keyword(keyword)
                .source(getSourceName())
                .metricType(metricType)
                .value(BigDecimal.valueOf(value))
                .dataDate(LocalDate.now())
                .rawData(matched == null ? null : matched.toString())
                .confidence(BigDecimal.ONE)
                .build();
    }

    /** base_url 语义为 origin，剥掉结尾斜杠后再拼接固定路径，避免出现双斜杠 */
    private static String resolveBaseUrl(Map<String, Object> config) {
        Object value = config == null ? null : config.get("base_url");
        String baseUrl = value == null || value.toString().isBlank()
                ? DEFAULT_BASE_URL : value.toString().trim();
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        return baseUrl;
    }

    private static String resolveUserAgent(Map<String, Object> config) {
        Object value = config == null ? null : config.get("user_agent");
        return value == null || value.toString().isBlank() ? DEFAULT_USER_AGENT : value.toString();
    }

    /** 配置值可能来自 JSON/数据库, 类型不固定, 统一按字符串解析并容错 */
    private static int resolveRateLimit(Map<String, Object> config) {
        Object value = config == null ? null : config.get("rate_limit_per_minute");
        if (value == null) {
            return DEFAULT_RATE_LIMIT_PER_MINUTE;
        }
        try {
            return Integer.parseInt(value.toString().trim());
        } catch (NumberFormatException e) {
            log.warn("[微博热搜] rate_limit_per_minute 配置非法, 使用默认值 {}: {}", DEFAULT_RATE_LIMIT_PER_MINUTE, value);
            return DEFAULT_RATE_LIMIT_PER_MINUTE;
        }
    }

    private static boolean resolveRespectRobots(Map<String, Object> config) {
        Object value = config == null ? null : config.get("respect_robots_txt");
        if (value == null) {
            return true;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        return !"false".equalsIgnoreCase(value.toString().trim());
    }

    private static Map<String, String> buildHeaders(String userAgent) {
        return Map.of(
                "User-Agent", userAgent,
                "Referer", "https://weibo.com/",
                "Accept", "application/json, text/plain, */*");
    }
}
