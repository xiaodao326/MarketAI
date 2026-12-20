package com.marketai.backend.ai.datasource.crawler;

import lombok.extern.slf4j.Slf4j;
import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 爬虫统一 HTTP 客户端
 *
 * 为什么不直接裸调 HttpRequest / OkHttp:
 *   1. 统一连接池与超时控制, 防止慢源拖死采集线程池
 *   2. 按 Host 维度礼貌限速 (per-host min interval), 降低触发目标站点 429 限流的概率
 *   3. 轮换常见浏览器 User-Agent 并附带标准请求头
 *   4. 仅对网络抖动和 5xx 做指数退避重试; 对 401/403/404 直接透传, 不做无效重试
 */
@Slf4j
@Component
public class CrawlerHttpClient {

    private static final List<String> USER_AGENTS = List.of(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36",
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Safari/605.1.15"
    );

    private final OkHttpClient client;
    private final long minHostIntervalMs;
    private final int maxRetries;
    private final Map<String, Long> lastHostRequestTime = new ConcurrentHashMap<>();

    public CrawlerHttpClient() {
        this(defaultClient(), 250L, 2);
    }

    /** 供单元测试注入自定义超时 / 零限速 / 重试次数 */
    public CrawlerHttpClient(OkHttpClient client, long minHostIntervalMs, int maxRetries) {
        this.client = client;
        this.minHostIntervalMs = minHostIntervalMs;
        this.maxRetries = Math.max(0, maxRetries);
    }

    private static OkHttpClient defaultClient() {
        return new OkHttpClient.Builder()
                .connectTimeout(Duration.ofSeconds(8))
                .readTimeout(Duration.ofSeconds(12))
                .writeTimeout(Duration.ofSeconds(8))
                .followRedirects(true)
                .build();
    }

    public HttpResult get(String url) throws IOException {
        return get(url, Map.of());
    }

    public HttpResult get(String url, Map<String, String> headers) throws IOException {
        Request.Builder builder = new Request.Builder()
                .url(url)
                .get();
        applyDefaultHeaders(builder, headers);
        return executeWithRetry(builder.build());
    }

    public HttpResult postForm(String url, Map<String, String> headers, Map<String, String> formParams) throws IOException {
        FormBody.Builder form = new FormBody.Builder(StandardCharsets.UTF_8);
        if (formParams != null) {
            formParams.forEach((k, v) -> {
                if (k != null && v != null) {
                    form.add(k, v);
                }
            });
        }
        Request.Builder builder = new Request.Builder()
                .url(url)
                .post(form.build());
        applyDefaultHeaders(builder, headers);
        return executeWithRetry(builder.build());
    }

    private void applyDefaultHeaders(Request.Builder builder, Map<String, String> customHeaders) {
        boolean hasUa = false;
        boolean hasAccept = false;
        if (customHeaders != null) {
            for (Map.Entry<String, String> entry : customHeaders.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) continue;
                String lower = entry.getKey().toLowerCase();
                if ("user-agent".equals(lower)) hasUa = true;
                if ("accept".equals(lower)) hasAccept = true;
                builder.header(entry.getKey(), entry.getValue());
            }
        }
        if (!hasUa) {
            builder.header("User-Agent", randomUserAgent());
        }
        if (!hasAccept) {
            builder.header("Accept", "application/json, text/plain, */*");
        }
        builder.header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
    }

    private HttpResult executeWithRetry(Request request) throws IOException {
        String host = extractHost(request.url().toString());
        IOException lastIo = null;
        HttpResult lastServerError = null;

        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            throttleHost(host);
            try (Response response = client.newCall(request).execute()) {
                int code = response.code();
                String body = response.body() == null ? "" : response.body().string();
                HttpResult result = new HttpResult(code, body);

                // 2xx / 3xx / 4xx 直接返回 (4xx 如 401/403/404/429 不盲目重试)
                if (code < 500) {
                    return result;
                }
                lastServerError = result;
                log.warn("[CrawlerHttp] 服务端 {} 错误 (attempt {}/{}): url={}",
                        code, attempt + 1, maxRetries + 1, request.url());
            } catch (IOException e) {
                lastIo = e;
                log.warn("[CrawlerHttp] 请求异常 (attempt {}/{}): url={}, err={}",
                        attempt + 1, maxRetries + 1, request.url(), e.getMessage());
            }

            if (attempt < maxRetries) {
                sleepBackoff(attempt);
            }
        }

        if (lastServerError != null) {
            return lastServerError;
        }
        throw lastIo != null ? lastIo : new IOException("HTTP 请求失败: " + request.url());
    }

    /** 按 Host 做最小请求间隔控制, 避免短时间密集请求同一域名 */
    private void throttleHost(String host) {
        if (minHostIntervalMs <= 0 || host == null) return;
        long now = System.currentTimeMillis();
        Long prev = lastHostRequestTime.put(host, now);
        if (prev != null) {
            long wait = minHostIntervalMs - (now - prev);
            if (wait > 0) {
                try {
                    Thread.sleep(wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private void sleepBackoff(int attempt) {
        long delayMs = (1L << attempt) * 500L;
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private String extractHost(String url) {
        try {
            return URI.create(url).getHost();
        } catch (Exception e) {
            return null;
        }
    }

    private String randomUserAgent() {
        return USER_AGENTS.get(ThreadLocalRandom.current().nextInt(USER_AGENTS.size()));
    }

    public static String urlEncode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    public record HttpResult(int statusCode, String body) {
        public boolean isSuccessful() {
            return statusCode >= 200 && statusCode < 300;
        }
    }
}
