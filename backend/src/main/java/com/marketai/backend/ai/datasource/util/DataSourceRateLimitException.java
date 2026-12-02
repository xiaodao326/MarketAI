package com.marketai.backend.ai.datasource.util;

/**
 * 数据源限流等待超时或被中断。
 * <p>
 * 限流失败必须显式抛出，不能返回空结果，避免把限流伪装成采集成功。
 */
public class DataSourceRateLimitException extends RuntimeException {

    public DataSourceRateLimitException(String message) {
        super(message);
    }

    public DataSourceRateLimitException(String message, Throwable cause) {
        super(message, cause);
    }
}
