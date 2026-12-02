package com.marketai.backend.ai.datasource.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * 按数据源维度的令牌桶限流器。
 * <p>
 * 每个逻辑 HTTP 请求前 acquire 一次；{@code HttpUtils} 内部的重试属于同一次逻辑请求，不重复占令牌。
 * 等待超过上限或线程被中断时抛 {@link DataSourceRateLimitException}，绝不静默放行。
 */
@Slf4j
@Component
public class SourceRateLimiter {

    static final long DEFAULT_MAX_WAIT_NANOS = TimeUnit.SECONDS.toNanos(60);
    private static final long NANOS_PER_MINUTE = TimeUnit.MINUTES.toNanos(1);

    private final LongSupplier nanoTime;
    private final long maxWaitNanos;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    public SourceRateLimiter() {
        this(System::nanoTime, DEFAULT_MAX_WAIT_NANOS);
    }

    /** 测试专用：注入可控时钟与最大等待时间 */
    SourceRateLimiter(LongSupplier nanoTime, long maxWaitNanos) {
        this.nanoTime = nanoTime;
        this.maxWaitNanos = maxWaitNanos;
    }

    /**
     * 获取一个令牌，必要时阻塞等待。
     *
     * @param sourceCode       数据源编码，不同数据源互不影响
     * @param permitsPerMinute 每分钟允许的请求数，<=0 表示不限流
     */
    public void acquire(String sourceCode, int permitsPerMinute) {
        if (permitsPerMinute <= 0) {
            return;
        }
        long intervalNanos = NANOS_PER_MINUTE / permitsPerMinute;
        Bucket bucket = buckets.computeIfAbsent(sourceCode, key -> new Bucket());
        synchronized (bucket) {
            long now = nanoTime.getAsLong();
            long waitNanos = bucket.nextFreeNanos - now;
            if (waitNanos > 0) {
                if (waitNanos > maxWaitNanos) {
                    throw new DataSourceRateLimitException(String.format(
                            "数据源 %s 限流等待超时: 需要 %dms, 上限 %dms",
                            sourceCode,
                            TimeUnit.NANOSECONDS.toMillis(waitNanos),
                            TimeUnit.NANOSECONDS.toMillis(maxWaitNanos)));
                }
                log.debug("[SourceRateLimiter] source={} 等待 {}ms",
                        sourceCode, TimeUnit.NANOSECONDS.toMillis(waitNanos));
                sleepNanos(waitNanos, sourceCode);
                now = nanoTime.getAsLong();
            }
            bucket.nextFreeNanos = Math.max(bucket.nextFreeNanos, now) + intervalNanos;
        }
    }

    private void sleepNanos(long nanos, String sourceCode) {
        try {
            TimeUnit.NANOSECONDS.sleep(nanos);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DataSourceRateLimitException("数据源 " + sourceCode + " 限流等待被中断", e);
        }
    }

    /** 每个数据源一个桶，只记录下一次可获取令牌的时间点 */
    private static final class Bucket {
        private long nextFreeNanos;
    }
}
