package com.marketai.backend.service.export;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.config.ShareLinkProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 分享密码尝试限流：按 token + IP 计数，窗口内错误次数超限后拒绝继续尝试。
 *
 * <p>key 形如 {@code share:pwd:{token}:{ip}}，首次错误时设置 15 分钟过期；
 * 密码校验成功后由调用方清除计数。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SharePasswordRateLimiter {

    private static final String KEY_PREFIX = "share:pwd:";

    private final StringRedisTemplate redisTemplate;
    private final ShareLinkProperties properties;

    /**
     * 校验当前 token + IP 是否仍允许尝试，超限抛出 429。
     */
    public void checkAllowed(String token, String ip) {
        String value = redisTemplate.opsForValue().get(key(token, ip));
        long count = value == null ? 0L : Long.parseLong(value);
        if (count >= properties.getPasswordMaxAttempts()) {
            log.warn("[分享密码] 尝试次数超限: token={}, ip={}, count={}", token, ip, count);
            throw new BusinessException(429, "分享密码尝试次数过多");
        }
    }

    /**
     * 记录一次密码错误：INCR 并在首次计数时设置窗口过期时间。
     */
    public void recordFailure(String token, String ip) {
        String key = key(token, ip);
        Long count = redisTemplate.opsForValue().increment(key);
        if (count != null && count == 1L) {
            redisTemplate.expire(key, java.time.Duration.ofMinutes(
                    properties.getPasswordWindowMinutes()));
        }
    }

    /**
     * 密码校验成功，清除该 token + IP 的失败计数。
     */
    public void clear(String token, String ip) {
        redisTemplate.delete(key(token, ip));
    }

    private String key(String token, String ip) {
        return KEY_PREFIX + token + ":" + (ip == null ? "" : ip);
    }
}
