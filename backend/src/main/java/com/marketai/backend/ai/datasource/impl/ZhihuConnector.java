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
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 知乎热榜真实爬虫连接器
 *
 * 采集策略:
 *   1. 当日数据优先请求知乎热榜公开 API (/api/v3/feed/topstory/hot-lists/total), 可选附带 cookie_token
 *   2. 历史日期或实时接口受限时, 降级读取开源知乎热榜每日快照
 *   3. 自动解析 "1234 万热度" 等中文热度文本为标准数值
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ZhihuConnector implements DataSourceConnector {

    private static final String DEFAULT_LIVE_URL = "https://www.zhihu.com/api/v3/feed/topstory/hot-lists/total?limit=50";
    private static final String DEFAULT_ARCHIVE_URL =
            "https://raw.githubusercontent.com/justjavac/zhihu-trending-hot-search/master/raw/";
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final Pattern HEAT_PATTERN = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)\\s*(万|亿)?");

    private final CrawlerHttpClient httpClient;
    private final ObjectMapper objectMapper;

    @Override public String getSourceName() { return "zhihu"; }
    @Override public String getDisplayName() { return "知乎热榜"; }
    @Override public String getCategory() { return "social"; }
    @Override public String getMetricType() { return "social_mentions"; }
    @Override public String getCrawlMode() { return "hybrid"; }
    @Override public double getDefaultConfidence() { return 0.85; }

    @Override
    public String getDescription() {
        return "抓取知乎热榜问题、讨论摘要与热度值；支持配置 Cookie 提升实时抓取稳定性";
    }

    @Override
    public List<String> getConfigFields() {
        return List.of("live_url", "archive_url", "cookie_token");
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate) {
        return fetch(keyword, startDate, endDate, Map.of());
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate, Map<String, Object> config) {
        String liveUrl = getString(config, "live_url", "live-url", DEFAULT_LIVE_URL);
        String archiveBase = ensureTrailingSlash(getString(config, "archive_url", "archive-url", DEFAULT_ARCHIVE_URL));
        String cookie = getString(config, "cookie_token", "cookie", "");

        List<TrendDataPoint> result = new ArrayList<>();
        LocalDate today = LocalDate.now();
        LocalDate cur = startDate;

        while (!cur.isAfter(endDate)) {
            try {
                if (cur.equals(today)) {
                    TrendDataPoint live = tryFetchLiveHotList(keyword, cur, liveUrl, cookie);
                    if (live != null) {
                        result.add(live);
                        cur = cur.plusDays(1);
                        continue;
                    }
                }
                result.add(fetchArchiveDay(keyword, cur, archiveBase));
            } catch (Exception e) {
                log.warn("[知乎热榜] 单日采集跳过: date={}, keyword={}, err={}", cur, keyword, e.getMessage());
            }
            cur = cur.plusDays(1);
        }

        return result;
    }

    private TrendDataPoint tryFetchLiveHotList(String keyword, LocalDate date, String liveUrl, String cookie) {
        try {
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Referer", "https://www.zhihu.com/hot");
            if (!cookie.isBlank()) {
                headers.put("Cookie", cookie);
            }
            CrawlerHttpClient.HttpResult resp = httpClient.get(liveUrl, headers);
            if (!resp.isSuccessful()) return null;

            JsonNode data = objectMapper.readTree(resp.body()).path("data");
            if (!data.isArray() || data.isEmpty()) return null;

            String kwLower = keyword.toLowerCase(Locale.ROOT);
            long totalHeat = 0;
            List<Map<String, Object>> matched = new ArrayList<>();

            for (JsonNode item : data) {
                JsonNode target = item.path("target");
                String title = target.path("title").asText("");
                String excerpt = target.path("excerpt").asText("");
                String detailText = item.path("detail_text").asText("");

                if (title.toLowerCase(Locale.ROOT).contains(kwLower)
                        || excerpt.toLowerCase(Locale.ROOT).contains(kwLower)) {
                    long heat = parseChineseHeat(detailText);
                    totalHeat += heat;
                    if (matched.size() < 5) {
                        Map<String, Object> topic = new LinkedHashMap<>();
                        topic.put("title", title);
                        topic.put("heatText", detailText);
                        topic.put("heat", heat);
                        topic.put("url", target.path("url").asText(""));
                        matched.add(topic);
                    }
                }
            }

            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("mode", "zhihu_live");
            raw.put("totalHotItems", data.size());
            raw.put("matchedCount", matched.size());
            raw.put("matchedTopics", matched);

            return TrendDataPoint.builder()
                    .keyword(keyword)
                    .source(getSourceName())
                    .metricType(getMetricType())
                    .value(BigDecimal.valueOf(totalHeat))
                    .confidence(BigDecimal.valueOf(0.92))
                    .dataDate(date)
                    .rawData(raw)
                    .build();
        } catch (Exception e) {
            log.debug("[知乎热榜] 实时接口降级: {}", e.getMessage());
            return null;
        }
    }

    private TrendDataPoint fetchArchiveDay(String keyword, LocalDate date, String archiveBase) throws Exception {
        String url = archiveBase + date.format(DATE_FMT) + ".json";
        CrawlerHttpClient.HttpResult resp = httpClient.get(url);
        if (!resp.isSuccessful()) {
            throw new IllegalStateException("HTTP " + resp.statusCode() + ": " + url);
        }

        JsonNode arr = objectMapper.readTree(resp.body());
        String kwLower = keyword.toLowerCase(Locale.ROOT);
        long heatScore = 0;
        List<Map<String, Object>> matched = new ArrayList<>();

        int rank = 0;
        for (JsonNode item : arr) {
            rank++;
            String title = item.path("query").asText(item.path("title").asText(""));
            String display = item.path("display_query").asText(title);
            if (title.toLowerCase(Locale.ROOT).contains(kwLower)
                    || display.toLowerCase(Locale.ROOT).contains(kwLower)) {
                // 开源快照未含热度数值时, 按排名权重折算 (榜首 50000, 依次递减)
                long itemHeat = item.has("hot")
                        ? item.path("hot").asLong(0)
                        : Math.max(5000L, (51L - Math.min(rank, 50)) * 1000L);
                heatScore += itemHeat;
                if (matched.size() < 5) {
                    matched.add(Map.of("title", display, "rank", rank, "heat", itemHeat));
                }
            }
        }

        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("mode", "zhihu_archive");
        raw.put("matchedCount", matched.size());
        if (!matched.isEmpty()) raw.put("matchedTopics", matched);

        return TrendDataPoint.builder()
                .keyword(keyword)
                .source(getSourceName())
                .metricType(getMetricType())
                .value(BigDecimal.valueOf(heatScore))
                .confidence(BigDecimal.valueOf(getDefaultConfidence()))
                .dataDate(date)
                .rawData(raw)
                .build();
    }

    /** 解析知乎中文热度文案, 如 "1234 万热度" -> 12340000 */
    static long parseChineseHeat(String text) {
        if (text == null || text.isBlank()) return 0L;
        Matcher m = HEAT_PATTERN.matcher(text.replace(",", ""));
        if (!m.find()) return 0L;
        double num = Double.parseDouble(m.group(1));
        String unit = m.group(2);
        if ("万".equals(unit)) return Math.round(num * 10_000);
        if ("亿".equals(unit)) return Math.round(num * 100_000_000);
        return Math.round(num);
    }

    @Override
    public boolean healthCheck() {
        return healthCheck(Map.of());
    }

    @Override
    public boolean healthCheck(Map<String, Object> config) {
        String liveUrl = getString(config, "live_url", "live-url", DEFAULT_LIVE_URL);
        String cookie = getString(config, "cookie_token", "cookie", "");
        try {
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Referer", "https://www.zhihu.com/hot");
            if (!cookie.isBlank()) headers.put("Cookie", cookie);
            CrawlerHttpClient.HttpResult resp = httpClient.get(liveUrl, headers);
            if (resp.isSuccessful() && objectMapper.readTree(resp.body()).path("data").isArray()) {
                return true;
            }
        } catch (Exception ignored) {
            // 降级检查快照仓库
        }

        String archiveBase = ensureTrailingSlash(getString(config, "archive_url", "archive-url", DEFAULT_ARCHIVE_URL));
        try {
            String url = archiveBase + LocalDate.now().minusDays(2).format(DATE_FMT) + ".json";
            CrawlerHttpClient.HttpResult resp = httpClient.get(url);
            return resp.isSuccessful() && objectMapper.readTree(resp.body()).isArray();
        } catch (Exception e) {
            log.warn("[知乎热榜] 健康检查失败: {}", e.getMessage());
            return false;
        }
    }

    private String getString(Map<String, Object> config, String key1, String key2, String fallback) {
        if (config == null) return fallback;
        Object v = config.getOrDefault(key1, config.get(key2));
        if (v == null || String.valueOf(v).isBlank()) return fallback;
        return String.valueOf(v).trim();
    }

    private String ensureTrailingSlash(String url) {
        return url.endsWith("/") ? url : url + "/";
    }
}
