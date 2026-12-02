package com.marketai.backend.ai.datasource.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("SourceRateLimiter 单元测试")
class SourceRateLimiterTest {

    private static final long DEFAULT_MAX_WAIT_NANOS = TimeUnit.SECONDS.toNanos(60);

    @Test
    @DisplayName("60000 次/分钟: 第二次 acquire 至少等待 1ms")
    void shouldWaitIntervalBetweenAcquires() {
        // 固定时钟: 第二次调用只能通过真实等待满足 1ms 间隔
        SourceRateLimiter limiter = new SourceRateLimiter(() -> 0L, DEFAULT_MAX_WAIT_NANOS);

        limiter.acquire("weibo", 60_000);
        long start = System.nanoTime();
        limiter.acquire("weibo", 60_000);
        long elapsedNanos = System.nanoTime() - start;

        assertThat(elapsedNanos).isGreaterThanOrEqualTo(TimeUnit.MILLISECONDS.toNanos(1));
    }

    @Test
    @DisplayName("permits<=0 表示不限流: 不读取时钟也不等待")
    void shouldNotWaitWhenPermitsDisabled() {
        AtomicInteger clockCalls = new AtomicInteger();
        SourceRateLimiter limiter = new SourceRateLimiter(() -> {
            clockCalls.incrementAndGet();
            return 0L;
        }, 0L);

        limiter.acquire("weibo", 0);
        limiter.acquire("weibo", -1);

        assertThat(clockCalls).hasValue(0);
    }

    @Test
    @DisplayName("最长等待超限时抛 DataSourceRateLimitException")
    void shouldThrowWhenMaxWaitExceeded() {
        // maxWaitNanos=0 且第二次需要等待 6s(10 次/分钟)
        SourceRateLimiter limiter = new SourceRateLimiter(() -> 0L, 0L);

        limiter.acquire("weibo", 10);

        assertThatThrownBy(() -> limiter.acquire("weibo", 10))
                .isInstanceOf(DataSourceRateLimitException.class);
    }
}
