package com.marketai.backend.ai.datasource.impl;

import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;


/**
 * 微博热搜连接器
 * 数据来源: https://github.com/justjavac/weibo-trending-hot-search (开源每日快照)
 * 数据格式: [{"rank":N,"title":"...","hot":N,"url":"...","category":"..."}, ...]
 * 匹配策略: 标题包含关键词 -> 取最高热度值作为 social_mentions 指标
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WeiboHotConnector implements DataSourceConnector {

    private static final String DEFAULT_BASE_URL =
            "https://raw.githubusercontent.com/justjavac/weibo-trending-hot-search/master/raw/";
    private static final int TIMEOUT_MS = 10_000;
    private static final int MAX_RETRIES = 3;
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ISO_LOCAL_DATE;

    private final ObjectMapper objectMapper;

    @Override
    public String getSourceName() {
        return "weibo";
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate) {
        return fetch(keyword, startDate, endDate, Map.of());
    }

    @Override
    public List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate,
                                      Map<String, Object> config) {
        String baseUrl = resolveBaseUrl(config);
        log.info("[微博热搜] 开始采集: keyword={}, {} -> {}", keyword, startDate, endDate);
        List<TrendDataPoint> result = new ArrayList<>();

        int totalDays = 0;
        int successDays = 0;
        Exception lastError = null;
        LocalDate current = startDate;
        while (!current.isAfter(endDate)) {
            totalDays++;
            try {
                result.add(fetchSingleDay(keyword, current, baseUrl));
                successDays++;
            } catch (Exception e) {
                lastError = e;
                log.warn("[微博热搜] 单日采集失败, 跳过: date={}, keyword={}, error={}",
                        current, keyword, e.getMessage());
            }
            current = current.plusDays(1);
        }

        // 所有日期都失败说明数据源不可用, 上抛异常让重试/日志/健康检查生效;
        // 全部成功但没有关键词命中属于正常空结果, 返回空列表。
        if (totalDays > 0 && successDays == 0) {
            throw new IllegalStateException(
                    "微博热搜采集失败: " + totalDays + " 天全部请求失败: " + lastError.getMessage(), lastError);
        }

        log.info("[微博热搜] 采集完成: keyword={}, {} 条数据, 成功 {}/{} 天",
                keyword, result.size(), successDays, totalDays);
        return result;
    }

    private TrendDataPoint fetchSingleDay(String keyword, LocalDate date, String baseUrl) throws Exception {
        String url = baseUrl + date.format(DATE_FMT) + ".json";
        String body = fetchWithRetry(url);

        JsonNode root = objectMapper.readTree(body);

        long maxHot = 0;
        JsonNode matchedItem = null;
        for (JsonNode item : root) {
            // 新格式: {"title":"...","hot":N,...}  旧格式: [rank, title, hot, ...]
            String title;
            long hot;
            if (item.isObject()) {
                JsonNode titleNode = item.get("title");
                JsonNode hotNode = item.has("hot") ? item.get("hot") : item.get("hot_value");
                if (titleNode == null || hotNode == null) continue;
                title = titleNode.asText();
                hot = hotNode.asLong();
            } else if (item.isArray() && item.size() >= 3) {
                title = item.get(1).asText();
                hot = item.get(2).asLong();
            } else {
                continue;
            }
            if (title.contains(keyword) && (matchedItem == null || hot > maxHot)) {
                maxHot = hot;
                matchedItem = item;
            }
        }

        // 命中的微博条目序列化为合法 JSON 备份; 未命中时为 null
        String rawData = matchedItem == null ? null : objectMapper.writeValueAsString(matchedItem);

        // maxHot=0 表示当日该关键词未上榜, 仍记录为 0 便于分析趋势缺口
        return TrendDataPoint.builder()
                .keyword(keyword)
                .source(getSourceName())
                .metricType("social_mentions")
                .value(BigDecimal.valueOf(maxHot))
                .dataDate(date)
                .rawData(rawData)
                .confidence(BigDecimal.ONE)
                .build();
    }

    /**
     * 从有效配置读取 base_url, 未配置时回退到默认快照地址。
     * 统一补齐结尾的 "/", 避免拼接出 "host2026-12-01.json" 这类畸形 URL。
     */
    private static String resolveBaseUrl(Map<String, Object> config) {
        Object value = config == null ? null : config.get("base_url");
        if (value == null || value.toString().isBlank()) {
            return DEFAULT_BASE_URL;
        }
        String baseUrl = value.toString().trim();
        return baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
    }

    /**
     * 带指数退避的 HTTP GET, 最多重试 MAX_RETRIES 次
     * 退避时间: 1s -> 2s -> 4s
     * 404 表示该日期快照尚未生成, 直接抛出 (不计入重试次数)
     */
    String fetchWithRetry(String url) throws Exception {
        Exception last = null;
        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            try {
                HttpResponse resp = HttpRequest.get(url).timeout(TIMEOUT_MS).execute();
                if (resp.getStatus() == 404) {
                    throw new IllegalStateException("404: 快照文件不存在 " + url);
                }
                if (resp.getStatus() != 200) {
                    throw new IllegalStateException("HTTP " + resp.getStatus() + ": " + url);
                }
                return resp.body();
            } catch (IllegalStateException e) {
                // 404 / 非 200 不重试, 直接上抛
                throw e;
            } catch (Exception e) {
                last = e;
                if (attempt < MAX_RETRIES) {
                    long backoff = (1L << (attempt - 1)) * 1000;
                    log.warn("[微博热搜] 第 {}/{} 次请求失败, {}ms 后重试: url={}, error={}",
                            attempt, MAX_RETRIES, backoff, url, e.getMessage());
                    Thread.sleep(backoff);
                }
            }
        }
        throw last;
    }

    @Override
    public boolean healthCheck() {
        return healthCheck(Map.of());
    }

    @Override
    public boolean healthCheck(Map<String, Object> config) {
        String baseUrl = resolveBaseUrl(config);
        try {
            String url = baseUrl + LocalDate.now().minusDays(2).format(DATE_FMT) + ".json";
            String body = HttpRequest.get(url).timeout(5000).execute().body();
            return body != null && !body.isBlank() && objectMapper.readTree(body).isArray();
        } catch (Exception e) {
            log.warn("[微博热搜] 健康检查失败: {}", e.getMessage());
            return false;
        }
    }
}
