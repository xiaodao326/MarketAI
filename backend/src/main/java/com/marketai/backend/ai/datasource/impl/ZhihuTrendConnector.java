package com.marketai.backend.ai.datasource.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 知乎热榜连接器（真实接口）。
 * <p>
 * 数据来源：{@code GET https://www.zhihu.com/api/v3/feed/topstory/hot-lists/total?limit=50}，
 * 响应中的 {@code data[]} 为当前热榜。每个项目只请求一次热榜，再匹配项目所有关键词；
 * 每个关键词固定输出 {@code social_mentions}（命中条目关注数之和）与 {@code social_rank}
 * （最佳排名，数组下标 + 1）两个点，未命中记 0。
 * <p>
 * {@code trend_data} 是日粒度，这里取的是当日首次采集的快照。
 */
@Slf4j
@Component
public class ZhihuTrendConnector implements DataSourceConnector {

    private static final String DEFAULT_BASE_URL = "https://www.zhihu.com";
    private static final String HOT_LIST_PATH = "/api/v3/feed/topstory/hot-lists/total";
    private static final String PUBLIC_API_HOT_LIST_URL = "https://api.zhihu.com/topstory/hot-list";
    private static final Pattern CHINESE_HEAT_PATTERN = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)\\s*(万|亿)?");
    private static final String DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final int DEFAULT_RATE_LIMIT_PER_MINUTE = 20;
    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_RAW_ITEMS = 5;

    private static final String METRIC_MENTIONS = "social_mentions";
    private static final String METRIC_RANK = "social_rank";
    /** robots 禁止或接口 403 时的通用降级原因（不含 URL 等敏感信息） */
    private static final String DEGRADED_REASON = "robots/403";

    private final HttpUtils httpUtils;
    private final SourceRateLimiter rateLimiter;
    private final RobotsTxtChecker robotsTxtChecker;

    public ZhihuTrendConnector(HttpUtils httpUtils,
                               SourceRateLimiter rateLimiter,
                               RobotsTxtChecker robotsTxtChecker) {
        this.httpUtils = httpUtils;
        this.rateLimiter = rateLimiter;
        this.robotsTxtChecker = robotsTxtChecker;
    }

    @Override
    public String getSourceName() {
        return "zhihu";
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
        String url = buildUrl(config);
        String userAgent = resolveUserAgent(config);
        try {
            if (!robotsTxtChecker.isAllowed(url, userAgent, resolveRespectRobots(config))) {
                log.warn("[知乎热榜] robots.txt 禁止抓取, 健康检查判为不健康: url={}", url);
                return false;
            }
            // 健康检查也是一次真实逻辑请求, 同样占用限流令牌
            rateLimiter.acquire(getSourceName(), resolveRateLimit(config));
            try {
                JsonNode root = httpUtils.getJson(url, buildHeaders(userAgent, resolveCookie(config)));
                return root.path("data").isArray();
            } catch (DataSourceHttpException e) {
                if ((e.getStatusCode() == 401 || e.getStatusCode() == -1) && isDefaultZhihuOrigin(config)) {
                    JsonNode fallback = httpUtils.getJson(
                            PUBLIC_API_HOT_LIST_URL + "?limit=" + resolveLimit(config),
                            buildHeaders(userAgent, resolveCookie(config)));
                    return fallback.path("data").isArray();
                }
                throw e;
            }
        } catch (RuntimeException e) {
            // 403/网络/结构异常统一视为不健康, 不向上抛
            log.warn("[知乎热榜] 健康检查失败: {}", e.getMessage());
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
        String url = buildUrl(config);
        String userAgent = resolveUserAgent(config);
        if (!robotsTxtChecker.isAllowed(url, userAgent, resolveRespectRobots(config))) {
            log.warn("[知乎热榜] robots.txt 禁止抓取, 跳过本次采集: url={}", url);
            return new ProjectFetchResult(List.of(), 1, DEGRADED_REASON);
        }

        rateLimiter.acquire(getSourceName(), resolveRateLimit(config));

        JsonNode root;
        try {
            root = httpUtils.getJson(url, buildHeaders(userAgent, resolveCookie(config)));
        } catch (DataSourceHttpException e) {
            if ((e.getStatusCode() == 401 || e.getStatusCode() == -1) && isDefaultZhihuOrigin(config)) {
                // www.zhihu.com/api/v3 未带登录态(401)或握手重置(-1)时，自动切换免登录公开热榜接口 api.zhihu.com
                log.info("[知乎热榜] 主接口不可用 (HTTP {}), 自动回退 api.zhihu.com 免登录热榜接口", e.getStatusCode());
                root = httpUtils.getJson(
                        PUBLIC_API_HOT_LIST_URL + "?limit=" + resolveLimit(config),
                        buildHeaders(userAgent, resolveCookie(config)));
            } else if (e.getStatusCode() == 403) {
                // 知乎接口可能要求 Cookie/签名, 403 视为本次采集降级, 不触发采集器整体重试
                log.warn("[知乎热榜] 接口返回 403, 本次采集降级为空: {}", e.getMessage());
                return new ProjectFetchResult(List.of(), 1, DEGRADED_REASON);
            } else {
                throw e;
            }
        }

        JsonNode data = root.path("data");
        if (!data.isArray()) {
            throw new DataSourceHttpException(-1, "知乎热榜响应结构异常");
        }

        List<TrendDataPoint> points = new ArrayList<>(keywords.size() * 2);
        for (String keyword : keywords) {
            List<MatchedItem> matched = match(data, keyword);
            // 未命中时仍输出两个 0 值点, 保证日趋势连续、缺口语义明确
            long mentions = sumMentions(matched);
            long rank = bestRank(matched);
            String rawData = buildRawData(matched);
            points.add(buildPoint(keyword, METRIC_MENTIONS, mentions, rawData));
            points.add(buildPoint(keyword, METRIC_RANK, rank, rawData));
        }
        return new ProjectFetchResult(points, 0, null);
    }

    /**
     * 在热榜中匹配关键词（忽略大小写）：关键词出现在 title 或 excerpt 即命中，
     * 同时记录数组下标 + 1 作为排名。
     */
    private static List<MatchedItem> match(JsonNode data, String keyword) {
        List<MatchedItem> matched = new ArrayList<>();
        String needle = keyword.toLowerCase(Locale.ROOT);
        for (int i = 0; i < data.size(); i++) {
            JsonNode item = data.get(i);
            if (item == null || item.isNull()) {
                continue;
            }
            JsonNode target = item.path("target");
            String title = target.path("title").asText("");
            String excerpt = target.path("excerpt").asText("");
            if (title.toLowerCase(Locale.ROOT).contains(needle)
                    || excerpt.toLowerCase(Locale.ROOT).contains(needle)) {
                matched.add(new MatchedItem(item, i + 1));
            }
        }
        return matched;
    }

    /**
     * 关注数/热度之和：优先 follower_count，缺失时回退 answer_count，最后回退解析 detail_text 中文热度（如 "3390 万热度"）。
     */
    private static long sumMentions(List<MatchedItem> matched) {
        long total = 0;
        for (MatchedItem matchedItem : matched) {
            JsonNode metrics = matchedItem.item().path("target").path("metrics");
            JsonNode followerCount = metrics.path("follower_count");
            if (followerCount.isNumber()) {
                total += followerCount.asLong();
            } else if (metrics.path("answer_count").isNumber()) {
                total += Math.max(metrics.path("answer_count").asLong(0), 0);
            } else {
                total += parseChineseHeat(matchedItem.item().path("detail_text").asText(""));
            }
        }
        return total;
    }

    private static long parseChineseHeat(String text) {
        if (text == null || text.isBlank()) {
            return 0L;
        }
        Matcher m = CHINESE_HEAT_PATTERN.matcher(text.replace(",", ""));
        if (!m.find()) {
            return 0L;
        }
        double num = Double.parseDouble(m.group(1));
        String unit = m.group(2);
        if ("万".equals(unit)) return Math.round(num * 10_000);
        if ("亿".equals(unit)) return Math.round(num * 100_000_000);
        return Math.round(num);
    }

    private static boolean isDefaultZhihuOrigin(Map<String, Object> config) {
        return DEFAULT_BASE_URL.equalsIgnoreCase(resolveBaseUrl(config));
    }

    /** 最佳排名取所有命中条目中的最小值（数组下标 + 1），无命中记 0 */
    private static long bestRank(List<MatchedItem> matched) {
        return matched.stream()
                .mapToLong(MatchedItem::rank)
                .min()
                .orElse(0);
    }

    /** raw_data 保留命中条目数组（最多 5 条），未命中为 null */
    private static String buildRawData(List<MatchedItem> matched) {
        if (matched.isEmpty()) {
            return null;
        }
        ArrayNode array = JsonNodeFactory.instance.arrayNode();
        matched.stream()
                .limit(MAX_RAW_ITEMS)
                .forEach(matchedItem -> array.add(matchedItem.item()));
        return array.toString();
    }

    private TrendDataPoint buildPoint(String keyword, String metricType, long value, String rawData) {
        return TrendDataPoint.builder()
                .keyword(keyword)
                .source(getSourceName())
                .metricType(metricType)
                .value(BigDecimal.valueOf(value))
                .dataDate(LocalDate.now())
                .rawData(rawData)
                .confidence(BigDecimal.ONE)
                .build();
    }

    /** base_url 语义为 origin，剥掉结尾斜杠后再拼接固定路径与查询参数 */
    private static String resolveBaseUrl(Map<String, Object> config) {
        Object value = config == null ? null : config.get("base_url");
        String baseUrl = value == null || value.toString().isBlank()
                ? DEFAULT_BASE_URL : value.toString().trim();
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        return baseUrl;
    }

    private static String buildUrl(Map<String, Object> config) {
        return resolveBaseUrl(config) + HOT_LIST_PATH + "?limit=" + resolveLimit(config);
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
            log.warn("[知乎热榜] rate_limit_per_minute 配置非法, 使用默认值 {}: {}",
                    DEFAULT_RATE_LIMIT_PER_MINUTE, value);
            return DEFAULT_RATE_LIMIT_PER_MINUTE;
        }
    }

    private static int resolveLimit(Map<String, Object> config) {
        Object value = config == null ? null : config.get("limit");
        if (value == null) {
            return DEFAULT_LIMIT;
        }
        try {
            int limit = Integer.parseInt(value.toString().trim());
            return limit > 0 ? limit : DEFAULT_LIMIT;
        } catch (NumberFormatException e) {
            log.warn("[知乎热榜] limit 配置非法, 使用默认值 {}: {}", DEFAULT_LIMIT, value);
            return DEFAULT_LIMIT;
        }
    }

    /** 配置值可能是 Boolean 或字符串/数字, 统一容错解析 */
    private static boolean resolveRespectRobots(Map<String, Object> config) {
        Object value = config == null ? null : config.get("respect_robots_txt");
        if (value == null) {
            return true;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        String text = value.toString().trim();
        return !("false".equalsIgnoreCase(text) || "0".equals(text)
                || "no".equalsIgnoreCase(text) || "off".equalsIgnoreCase(text));
    }

    private static String resolveCookie(Map<String, Object> config) {
        if (config == null) return "";
        Object value = config.getOrDefault("cookie_token", config.get("cookie"));
        return value == null ? "" : value.toString().trim();
    }

    private static Map<String, String> buildHeaders(String userAgent, String cookie) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", userAgent);
        headers.put("Referer", "https://www.zhihu.com/hot");
        headers.put("Accept", "application/json");
        if (cookie != null && !cookie.isBlank()) {
            headers.put("Cookie", cookie);
        }
        return headers;
    }

    /** 命中的热榜条目及其排名（数组下标 + 1） */
    private record MatchedItem(JsonNode item, int rank) {
    }
}
