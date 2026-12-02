package com.marketai.backend.ai.datasource.util;

/**
 * 数据源 HTTP 请求失败。
 * <p>
 * statusCode 为 -1 表示网络层错误（未拿到 HTTP 响应）；
 * 4xx/5xx 时保留原始状态码，便于连接器区分 403 等可降级场景。
 */
public class DataSourceHttpException extends RuntimeException {

    private final int statusCode;

    public DataSourceHttpException(String message) {
        this(-1, message, null);
    }

    public DataSourceHttpException(int statusCode, String message) {
        this(statusCode, message, null);
    }

    public DataSourceHttpException(int statusCode, String message, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
    }

    public int getStatusCode() {
        return statusCode;
    }
}
