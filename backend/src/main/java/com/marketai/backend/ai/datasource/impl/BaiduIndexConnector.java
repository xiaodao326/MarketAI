package com.marketai.backend.ai.datasource.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.dto.ProjectFetchResult;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.util.DataSourceHttpException;
import com.marketai.backend.ai.datasource.util.HttpUtils;
import com.marketai.backend.ai.datasource.util.SourceRateLimiter;
import com.marketai.backend.entity.Project;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 百度指数真实连接器。
 *
 * <p>百度指数接口需要登录态：用户在前端提交 {@code BDUSS} Cookie 与 {@code Cipher-Text}
 * 请求头，凭据由数据源用户配置加密保存、接口只返回脱敏值。每次采集流程：</p>
 * <ol>
 *   <li>{@code /api/SearchApi/index} 获取加密的指数序列与 {@code uniqid}</li>
 *   <li>{@code /Interface/ptbk?uniqid=...} 获取码表</li>
 *   <li>按码表前后半段映射解密为日期/数值序列</li>
 * </ol>
 *
 * <p>没有凭据或凭据失效时返回空的降级结果，<b>不再生成模拟数据</b>。百度接口本身可能随
 * 版本变化失效，凭据也可能过期；失败原因写入同步日志，不记录 Cookie 原文。</p>
 */
@Slf4j
@Component
public class BaiduIndexConnector implements DataSourceConnector {

    private static final String SOURCE_NAME = "baidu_index";
    private static final String DEFAULT_BASE_URL = "https://index.baidu.com";
    private static final String SEARCH_PATH = "/api/SearchApi/index";
    private static final String PTBK_PATH = "/Interface/ptbk";
    private static final String METRIC_TYPE = "search_volume";
    private static final String COOKIE_KEY = "baidu_cookie_secret";
    private static final String CIPHER_KEY = "baidu_cipher_token";
    private static final String DEGRADED_MISSING_CREDENTIALS = "未配置百度指数 Cookie/Cipher-Text";
    private static final int DEFAULT_RATE_LIMIT_PER_MINUTE = 10;
    private static final BigDecimal CONFIDENCE = new BigDecimal("0.95");
    private static final Pattern PAIR_PATTERN =
            Pattern.compile("(\\d{4}-\\d{2}-\\d{2})[,\\s]+([0-9]+(?:\\.[0-9]+)?)");

    private final HttpUtils httpUtils;
    private final ObjectMapper objectMapper;
    private final SourceRateLimiter rateLimiter;

    public BaiduIndexConnector(HttpUtils httpUtils,
                               ObjectMapper objectMapper,
                               SourceRateLimiter rateLimiter) {
        this.httpUtils = httpUtils;
        this.objectMapper = objectMapper;
        this.rateLimiter = rateLimiter;
    }

    @Override
    public String getSourceName() {
        return SOURCE_NAME;
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate) {
        return fetch(keyword, startDate, endDate, Map.of());
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate,
                                      Map<String, Object> config) {
        if (keyword == null || keyword.isBlank()) {
            return List.of();
        }
        Project project = Project.builder().id(0L).keywords(List.of(keyword)).build();
        return fetchForProjectResult(project, startDate, endDate, config).getPoints();
    }

    @Override
    public List<TrendDataPoint> fetchForProject(Project project, LocalDate startDate, LocalDate endDate,
                                                Map<String, Object> config) {
        return fetchForProjectResult(project, startDate, endDate, config).getPoints();
    }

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
        String cookie = stringConfig(config, COOKIE_KEY);
        String cipher = stringConfig(config, CIPHER_KEY);
        if (cookie.isBlank() || cipher.isBlank()) {
            return new ProjectFetchResult(List.of(), 1, DEGRADED_MISSING_CREDENTIALS);
        }

        String baseUrl = resolveBaseUrl(config);
        int rateLimit = resolveRateLimit(config);
        int degraded = 0;
        int success = 0;
        List<TrendDataPoint> points = new ArrayList<>();
        for (String keyword : keywords) {
            try {
                rateLimiter.acquire(SOURCE_NAME, rateLimit);
                points.addAll(fetchKeyword(baseUrl, keyword, startDate, endDate, cookie, cipher));
                success++;
            } catch (RuntimeException e) {
                degraded++;
                log.warn("[百度指数] 关键词采集失败: keyword={}, error={}", keyword, e.getMessage());
            }
        }
        if (success == 0) {
            return new ProjectFetchResult(List.of(), Math.max(1, degraded), "百度指数接口不可用或凭据失效");
        }
        return new ProjectFetchResult(points, degraded,
                degraded > 0 ? degraded + " 个关键词采集失败" : null);
    }

    @Override
    public boolean healthCheck() {
        return healthCheck(Map.of());
    }

    @Override
    public boolean healthCheck(Map<String, Object> config) {
        String cookie = stringConfig(config, COOKIE_KEY);
        String cipher = stringConfig(config, CIPHER_KEY);
        if (cookie.isBlank() || cipher.isBlank()) {
            return false;
        }
        try {
            LocalDate today = LocalDate.now();
            List<TrendDataPoint> points = fetch("市场", today.minusDays(1), today, config);
            return !points.isEmpty();
        } catch (RuntimeException e) {
            log.warn("[百度指数] 健康检查失败: {}", e.getMessage());
            return false;
        }
    }

    private List<TrendDataPoint> fetchKeyword(String baseUrl, String keyword,
                                              LocalDate startDate, LocalDate endDate,
                                              String cookie, String cipher) {
        String word = encodeWord(keyword);
        String url = baseUrl + SEARCH_PATH
                + "?area=0&word=" + word
                + "&startDate=" + startDate
                + "&endDate=" + endDate;
        JsonNode root = httpUtils.getJson(url, headers(baseUrl, cookie, cipher));
        JsonNode data = root.path("data");
        int status = root.path("status").asInt(-1);
        if (status != 0 || !data.path("userIndexes").isArray() || data.path("userIndexes").isEmpty()) {
            throw new DataSourceHttpException(status, "百度指数返回异常状态: " + status);
        }
        JsonNode index = data.path("userIndexes").get(0).path("all");
        String encrypted = index.path("data").asText("");
        String uniqid = data.path("uniqid").asText("");
        if (encrypted.isBlank() || uniqid.isBlank()) {
            throw new DataSourceHttpException(-1, "百度指数缺少加密数据或 uniqid");
        }

        JsonNode keyRoot = httpUtils.getJson(
                baseUrl + PTBK_PATH + "?uniqid=" + URLEncoder.encode(uniqid, StandardCharsets.UTF_8),
                headers(baseUrl, cookie, cipher));
        String ptbk = keyRoot.path("data").asText("");
        if (ptbk.isBlank()) {
            throw new DataSourceHttpException(-1, "百度指数缺少 ptbk 码表");
        }

        String plain = decrypt(ptbk, encrypted);
        List<TrendDataPoint> points = new ArrayList<>();
        Matcher matcher = PAIR_PATTERN.matcher(plain);
        while (matcher.find()) {
            try {
                LocalDate date = LocalDate.parse(matcher.group(1));
                if (date.isBefore(startDate) || date.isAfter(endDate)) {
                    continue;
                }
                points.add(TrendDataPoint.builder()
                        .keyword(keyword)
                        .source(SOURCE_NAME)
                        .metricType(METRIC_TYPE)
                        .value(new BigDecimal(matcher.group(2)).setScale(2, RoundingMode.HALF_UP))
                        .dataDate(date)
                        .confidence(CONFIDENCE)
                        .build());
            } catch (DateTimeParseException | NumberFormatException e) {
                log.debug("[百度指数] 忽略无法解析的日期/数值: {}", matcher.group());
            }
        }
        return points;
    }

    /**
     * ptbk 是前后半段等长的码表：前半段字符 → 后半段字符。逐字符替换即还原明文。
     */
    private String decrypt(String ptbk, String encrypted) {
        if (ptbk.length() % 2 != 0) {
            throw new DataSourceHttpException(-1, "百度指数 ptbk 码表长度非法");
        }
        int half = ptbk.length() / 2;
        Map<Character, Character> mapping = new HashMap<>(half);
        for (int i = 0; i < half; i++) {
            mapping.put(ptbk.charAt(i), ptbk.charAt(half + i));
        }
        StringBuilder plain = new StringBuilder(encrypted.length());
        for (int i = 0; i < encrypted.length(); i++) {
            char current = encrypted.charAt(i);
            plain.append(mapping.getOrDefault(current, current));
        }
        return plain.toString();
    }

    private String encodeWord(String keyword) {
        try {
            List<Map<String, Object>> words = new ArrayList<>();
            Map<String, Object> word = new LinkedHashMap<>();
            word.put("name", keyword);
            word.put("wordType", 1);
            words.add(word);
            String json = objectMapper.writeValueAsString(List.of(words));
            return URLEncoder.encode(json, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new DataSourceHttpException(-1, "百度指数关键词编码失败");
        }
    }

    private Map<String, String> headers(String baseUrl, String cookie, String cipher) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Cookie", normalizeCookie(cookie));
        headers.put("Cipher-Text", cipher);
        headers.put("Referer", baseUrl + "/");
        headers.put("Accept", "application/json, text/plain, */*");
        return headers;
    }

    /** 允许用户粘贴完整 Cookie 串或仅 BDUSS 值。 */
    private String normalizeCookie(String cookie) {
        String value = cookie == null ? "" : cookie.trim();
        if (value.regionMatches(true, 0, "cookie:", 0, 7)) {
            value = value.substring(7).trim();
        }
        return value.toLowerCase().contains("bduss=") ? value : "BDUSS=" + value;
    }

    private String resolveBaseUrl(Map<String, Object> config) {
        Object value = config == null ? null : config.get("base_url");
        String baseUrl = value == null ? "" : String.valueOf(value).trim();
        if (baseUrl.isBlank()) {
            baseUrl = DEFAULT_BASE_URL;
        }
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    private int resolveRateLimit(Map<String, Object> config) {
        Object value = config == null ? null : config.get("rate_limit_per_minute");
        if (value instanceof Number number) {
            return Math.max(1, number.intValue());
        }
        try {
            return Math.max(1, Integer.parseInt(String.valueOf(value)));
        } catch (Exception ignored) {
            return DEFAULT_RATE_LIMIT_PER_MINUTE;
        }
    }

    private String stringConfig(Map<String, Object> config, String key) {
        Object value = config == null ? null : config.get(key);
        return value == null ? "" : String.valueOf(value).trim();
    }
}
