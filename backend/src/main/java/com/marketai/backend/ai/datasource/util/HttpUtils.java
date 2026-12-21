package com.marketai.backend.ai.datasource.util;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 数据源统一 HTTP 客户端。
 * <p>
 * 重试策略：网络异常 / 5xx / 429 最多请求 3 次，退避 1s、2s；
 * 429 优先读取 {@code Retry-After}。其他 4xx 不重试，直接抛 {@link DataSourceHttpException}。
 * 日志只记录 URL、状态码与耗时，绝不打印响应体。
 */
@Slf4j
@Component
public class HttpUtils {

    /** 默认浏览器 UA，降低公开接口对无 UA 请求的拦截概率 */
    static final String DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    private static final int MAX_ATTEMPTS = 3;
    private static final long RETRY_BASE_DELAY_MS = 1000L;
    /** Retry-After 最长等待时间，避免恶意/异常响应导致线程长时间挂起 */
    private static final long MAX_RETRY_AFTER_MS = 60_000L;

    private final OkHttpClient httpClient;
    private final ObjectMapper objectMapper;

    public HttpUtils(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .build();
    }

    /**
     * GET 请求，返回响应体文本。
     *
     * @param headers 额外请求头，同名时覆盖默认头（包括默认 UA）
     */
    public String get(String url, Map<String, String> headers) {
        DataSourceHttpException lastFailure = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            long start = System.currentTimeMillis();
            try (Response response = execute(url, headers)) {
                int status = response.code();
                String body = response.body() == null ? "" : response.body().string();
                long latency = System.currentTimeMillis() - start;
                log.info("[HttpUtils] GET {} -> {} ({}ms)", url, status, latency);

                if (response.isSuccessful()) {
                    return body;
                }
                if (status == 429) {
                    lastFailure = new DataSourceHttpException(status, "HTTP 429 限流: " + url);
                    if (attempt < MAX_ATTEMPTS) {
                        sleep(retryAfterMillis(response, attempt), url);
                        continue;
                    }
                    throw lastFailure;
                }
                if (status >= 500) {
                    lastFailure = new DataSourceHttpException(status, "HTTP " + status + ": " + url);
                    if (attempt < MAX_ATTEMPTS) {
                        sleep(backoffMillis(attempt), url);
                        continue;
                    }
                    throw lastFailure;
                }
                // 其余 4xx / 3xx 不重试
                throw new DataSourceHttpException(status, "HTTP " + status + ": " + url);
            } catch (IOException e) {
                lastFailure = new DataSourceHttpException(-1, "请求失败: " + url + ": " + e.getMessage(), e);
                log.warn("[HttpUtils] GET {} 网络异常 ({}/{}): {}", url, attempt, MAX_ATTEMPTS, e.getMessage());
                if (attempt < MAX_ATTEMPTS) {
                    sleep(backoffMillis(attempt), url);
                }
            }
        }
        throw lastFailure;
    }

    /** GET 并以 JSON 解析响应体 */
    public JsonNode getJson(String url, Map<String, String> headers) {
        String body = get(url, headers);
        try {
            return objectMapper.readTree(body);
        } catch (JsonProcessingException e) {
            throw new DataSourceHttpException(-1, "响应不是合法 JSON: " + url, e);
        }
    }

    /** GET 并返回 XML 原始文本（解析交给调用方） */
    public String getXml(String url, Map<String, String> headers) {
        return get(url, headers);
    }

    /**
     * POST application/x-www-form-urlencoded 请求，返回响应体文本。
     * 复用与 {@link #get} 一致的重试、限流与日志策略。
     */
    public String postForm(String url, Map<String, String> headers, Map<String, String> formParams) {
        FormBody.Builder form = new FormBody.Builder(StandardCharsets.UTF_8);
        if (formParams != null) {
            formParams.forEach((k, v) -> {
                if (k != null && v != null) {
                    form.add(k, v);
                }
            });
        }
        FormBody bodyObj = form.build();
        DataSourceHttpException lastFailure = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            long start = System.currentTimeMillis();
            Request.Builder builder = new Request.Builder()
                    .url(url)
                    .header("User-Agent", DEFAULT_USER_AGENT)
                    .post(bodyObj);
            if (headers != null) {
                headers.forEach(builder::header);
            }
            try (Response response = httpClient.newCall(builder.build()).execute()) {
                int status = response.code();
                String body = response.body() == null ? "" : response.body().string();
                long latency = System.currentTimeMillis() - start;
                log.info("[HttpUtils] POST {} -> {} ({}ms)", url, status, latency);

                if (response.isSuccessful()) {
                    return body;
                }
                if (status == 429) {
                    lastFailure = new DataSourceHttpException(status, "HTTP 429 限流: " + url);
                    if (attempt < MAX_ATTEMPTS) {
                        sleep(retryAfterMillis(response, attempt), url);
                        continue;
                    }
                    throw lastFailure;
                }
                if (status >= 500) {
                    lastFailure = new DataSourceHttpException(status, "HTTP " + status + ": " + url);
                    if (attempt < MAX_ATTEMPTS) {
                        sleep(backoffMillis(attempt), url);
                        continue;
                    }
                    throw lastFailure;
                }
                throw new DataSourceHttpException(status, "HTTP " + status + ": " + url);
            } catch (IOException e) {
                lastFailure = new DataSourceHttpException(-1, "请求失败: " + url + ": " + e.getMessage(), e);
                log.warn("[HttpUtils] POST {} 网络异常 ({}/{}): {}", url, attempt, MAX_ATTEMPTS, e.getMessage());
                if (attempt < MAX_ATTEMPTS) {
                    sleep(backoffMillis(attempt), url);
                }
            }
        }
        throw lastFailure;
    }

    /** UTF-8 URL 参数编码 */
    public static String urlEncode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private Response execute(String url, Map<String, String> headers) throws IOException {
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("User-Agent", DEFAULT_USER_AGENT);
        if (headers != null) {
            // OkHttp 的同名 header 会覆盖此前设置的值
            headers.forEach(builder::header);
        }
        return httpClient.newCall(builder.build()).execute();
    }

    private static long retryAfterMillis(Response response, int attempt) {
        String value = response.header("Retry-After");
        if (value != null) {
            try {
                long seconds = Long.parseLong(value.trim());
                if (seconds >= 0) {
                    return Math.min(TimeUnit.SECONDS.toMillis(seconds), MAX_RETRY_AFTER_MS);
                }
            } catch (NumberFormatException ignored) {
                // HTTP-date 格式不支持，回退到指数退避
            }
        }
        return backoffMillis(attempt);
    }

    private static long backoffMillis(int attempt) {
        return RETRY_BASE_DELAY_MS << (attempt - 1); // 1s -> 2s
    }

    private void sleep(long millis, String url) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DataSourceHttpException(-1, "请求被中断: " + url, e);
        }
    }
}
