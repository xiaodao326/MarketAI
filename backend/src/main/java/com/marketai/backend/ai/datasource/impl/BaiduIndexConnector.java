package com.marketai.backend.ai.datasource.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.crawler.CrawlerHttpClient;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 百度指数 & 百度搜索热度爬虫连接器
 *
 * 双模式采集:
 *   1. 配置了 bduss_token 时: 直连百度指数官方接口 (/api/SearchApi/index + /Interface/ptbk),
 *      使用 ptbk 字符映射表还原真实每日搜索指数 (confidence = 0.95)
 *   2. 未配置 bduss_token 时: 抓取百度公开热搜榜 (top.baidu.com) + 百度搜索下拉建议 (suggestion.baidu.com),
 *      聚合热榜命中分值与长尾搜索建议广度作为当日搜索热度信号 (confidence = 0.75)
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BaiduIndexConnector implements DataSourceConnector {

    private static final String DEFAULT_INDEX_BASE = "https://index.baidu.com/api";
    private static final String DEFAULT_PTBK_URL = "https://index.baidu.com/Interface/ptbk";
    private static final String DEFAULT_HOT_BOARD_URL = "https://top.baidu.com/api/board?platform=wise&tab=realtime";
    private static final String DEFAULT_SUGGEST_URL = "https://suggestion.baidu.com/su";

    private final CrawlerHttpClient httpClient;
    private final ObjectMapper objectMapper;

    @Override public String getSourceName() { return "baidu_index"; }
    @Override public String getDisplayName() { return "百度指数"; }
    @Override public String getCategory() { return "search"; }
    @Override public String getMetricType() { return "search_volume"; }
    @Override public String getCrawlMode() { return "hybrid"; }
    @Override public double getDefaultConfidence() { return 0.85; }

    @Override
    public String getDescription() {
        return "支持配置 BDUSS Cookie 直抓百度指数真实曲线（含 ptbk 解密）；未配置时自动抓取百度实时热搜与搜索建议热度";
    }

    @Override
    public List<String> getConfigFields() {
        return List.of("base_url", "bduss_token");
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate) {
        return fetch(keyword, startDate, endDate, Map.of());
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate, Map<String, Object> config) {
        String bduss = getString(config, "bduss_token", "bduss", "");
        if (!bduss.isBlank()) {
            return fetchViaBaiduIndexApi(keyword, startDate, endDate, config, bduss);
        }
        return fetchViaPublicBaiduSignals(keyword, endDate, config);
    }

    /** 模式 1: 使用 BDUSS Cookie 请求百度指数并执行 ptbk 解密 */
    private List<TrendDataPoint> fetchViaBaiduIndexApi(String keyword, LocalDate startDate, LocalDate endDate,
                                                       Map<String, Object> config, String bduss) {
        String baseUrl = trimTrailingSlash(getString(config, "base_url", "base-url", DEFAULT_INDEX_BASE));
        String ptbkUrl = getString(config, "ptbk_url", "ptbk-url", DEFAULT_PTBK_URL);

        String wordParam = "[[{\"name\":\"" + keyword.replace("\"", "") + "\",\"wordType\":1}]]";
        String indexUrl = baseUrl + "/SearchApi/index?area=0"
                + "&word=" + CrawlerHttpClient.urlEncode(wordParam)
                + "&startDate=" + startDate
                + "&endDate=" + endDate;

        Map<String, String> headers = Map.of(
                "Cookie", "BDUSS=" + bduss,
                "Referer", "https://index.baidu.com/v2/main/index.html"
        );

        try {
            CrawlerHttpClient.HttpResult resp = httpClient.get(indexUrl, headers);
            if (!resp.isSuccessful()) {
                throw new IllegalStateException("百度指数 API HTTP " + resp.statusCode());
            }
            JsonNode root = objectMapper.readTree(resp.body());
            if (root.path("status").asInt(-1) != 0) {
                throw new IllegalStateException("百度指数返回异常: " + root.path("message").asText("请检查 BDUSS 是否过期"));
            }

            JsonNode data = root.path("data");
            String uniqid = data.path("uniqid").asText("");
            JsonNode userIndexes = data.path("userIndexes");
            if (uniqid.isBlank() || !userIndexes.isArray() || userIndexes.isEmpty()) {
                throw new IllegalStateException("百度指数响应缺少 userIndexes/uniqid");
            }

            String encrypted = userIndexes.get(0).path("all").path("data").asText("");
            String apiStartDate = userIndexes.get(0).path("all").path("startDate").asText(startDate.toString());

            CrawlerHttpClient.HttpResult ptbkResp = httpClient.get(
                    ptbkUrl + "?uniqid=" + CrawlerHttpClient.urlEncode(uniqid), headers);
            if (!ptbkResp.isSuccessful()) {
                throw new IllegalStateException("百度指数 ptbk 获取失败 HTTP " + ptbkResp.statusCode());
            }
            String ptbk = objectMapper.readTree(ptbkResp.body()).path("data").asText("");
            List<Long> values = decryptBaiduIndexData(ptbk, encrypted);

            LocalDate cursor = LocalDate.parse(apiStartDate);
            List<TrendDataPoint> points = new ArrayList<>();
            for (Long v : values) {
                if (!cursor.isBefore(startDate) && !cursor.isAfter(endDate)) {
                    points.add(TrendDataPoint.builder()
                            .keyword(keyword)
                            .source(getSourceName())
                            .metricType(getMetricType())
                            .value(BigDecimal.valueOf(v))
                            .confidence(BigDecimal.valueOf(0.95))
                            .dataDate(cursor)
                            .rawData(Map.of("mode", "baidu_index_bduss"))
                            .build());
                }
                cursor = cursor.plusDays(1);
            }
            return points;
        } catch (Exception e) {
            throw new IllegalStateException("百度指数抓取失败: " + e.getMessage(), e);
        }
    }

    /**
     * 百度指数 ptbk 替换密码解密算法
     * ptbk 长度为 2N: 前 N 个字符为密文符号表, 后 N 个字符为明文字符 (数字与逗号)
     */
    public static List<Long> decryptBaiduIndexData(String ptbk, String encrypted) {
        if (ptbk == null || ptbk.length() < 2 || encrypted == null || encrypted.isBlank()) {
            return List.of();
        }
        int half = ptbk.length() / 2;
        Map<Character, Character> mapping = new HashMap<>(half);
        for (int i = 0; i < half; i++) {
            mapping.put(ptbk.charAt(i), ptbk.charAt(half + i));
        }
        StringBuilder decoded = new StringBuilder(encrypted.length());
        for (int i = 0; i < encrypted.length(); i++) {
            char c = encrypted.charAt(i);
            decoded.append(mapping.getOrDefault(c, c));
        }
        List<Long> out = new ArrayList<>();
        for (String part : decoded.toString().split(",")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                out.add(0L);
            } else {
                try {
                    out.add(Long.parseLong(trimmed));
                } catch (NumberFormatException e) {
                    out.add(0L);
                }
            }
        }
        return out;
    }

    /** 模式 2: 无需 BDUSS 的公开百度实时热搜 + 百度下拉搜索建议抓取 */
    private List<TrendDataPoint> fetchViaPublicBaiduSignals(String keyword, LocalDate targetDate,
                                                            Map<String, Object> config) {
        String hotUrl = getString(config, "hot_board_url", "hot-board-url", DEFAULT_HOT_BOARD_URL);
        String suggestBase = getString(config, "suggest_url", "suggest-url", DEFAULT_SUGGEST_URL);

        String kwLower = keyword.toLowerCase(Locale.ROOT);
        long hotScoreSum = 0;
        List<Map<String, Object>> matchedHot = new ArrayList<>();
        List<String> suggestions = new ArrayList<>();
        boolean anySuccess = false;

        // 1. 百度实时热搜榜
        try {
            CrawlerHttpClient.HttpResult hotResp = httpClient.get(hotUrl, Map.of("Referer", "https://top.baidu.com/"));
            if (hotResp.isSuccessful()) {
                anySuccess = true;
                JsonNode cards = objectMapper.readTree(hotResp.body()).path("data").path("cards");
                if (cards.isArray()) {
                    for (JsonNode card : cards) {
                        JsonNode contents = card.path("content");
                        if (!contents.isArray()) continue;
                        for (JsonNode item : contents) {
                            String word = item.path("word").asText(item.path("query").asText(""));
                            String desc = item.path("desc").asText("");
                            long score = item.path("hotScore").asLong(0);
                            if (word.toLowerCase(Locale.ROOT).contains(kwLower)
                                    || desc.toLowerCase(Locale.ROOT).contains(kwLower)) {
                                hotScoreSum += score;
                                if (matchedHot.size() < 5) {
                                    matchedHot.add(Map.of("word", word, "hotScore", score));
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.debug("[百度指数] 百度热搜抓取失败: {}", e.getMessage());
        }

        // 2. 百度搜索下拉建议 (OpenSearch JSON 格式: ["kw", ["sug1", "sug2", ...]])
        try {
            String sugUrl = suggestBase + "?wd=" + CrawlerHttpClient.urlEncode(keyword) + "&action=opensearch";
            CrawlerHttpClient.HttpResult sugResp = httpClient.get(sugUrl);
            if (sugResp.isSuccessful()) {
                anySuccess = true;
                JsonNode arr = objectMapper.readTree(sugResp.body());
                if (arr.isArray() && arr.size() >= 2 && arr.get(1).isArray()) {
                    for (JsonNode s : arr.get(1)) {
                        String text = s.asText("");
                        if (!text.isBlank()) suggestions.add(text);
                    }
                }
            }
        } catch (Exception e) {
            log.debug("[百度指数] 百度搜索建议抓取失败: {}", e.getMessage());
        }

        if (!anySuccess) {
            throw new IllegalStateException("百度公开搜索接口均不可达, 请检查网络或配置 bduss_token");
        }

        // 综合热度: 若上热搜取热搜分值, 否则按搜索建议长尾词数量折算基础搜索热度 (每条建议 350)
        long compositeValue = hotScoreSum > 0 ? hotScoreSum : suggestions.size() * 350L;

        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("mode", "baidu_public");
        raw.put("hotBoardMatches", matchedHot);
        raw.put("suggestionsCount", suggestions.size());
        raw.put("suggestions", suggestions);

        return List.of(TrendDataPoint.builder()
                .keyword(keyword)
                .source(getSourceName())
                .metricType(getMetricType())
                .value(BigDecimal.valueOf(compositeValue))
                .confidence(BigDecimal.valueOf(0.75))
                .dataDate(targetDate)
                .rawData(raw)
                .build());
    }

    @Override
    public boolean healthCheck() {
        return healthCheck(Map.of());
    }

    @Override
    public boolean healthCheck(Map<String, Object> config) {
        String suggestBase = getString(config, "suggest_url", "suggest-url", DEFAULT_SUGGEST_URL);
        try {
            CrawlerHttpClient.HttpResult resp = httpClient.get(suggestBase + "?wd=AI&action=opensearch");
            return resp.isSuccessful() && objectMapper.readTree(resp.body()).isArray();
        } catch (Exception e) {
            log.warn("[百度指数] 健康检查失败: {}", e.getMessage());
            return false;
        }
    }

    private String getString(Map<String, Object> config, String key1, String key2, String fallback) {
        if (config == null) return fallback;
        Object v = config.getOrDefault(key1, config.get(key2));
        if (v == null || String.valueOf(v).isBlank()) return fallback;
        return String.valueOf(v).trim();
    }

    private String trimTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
