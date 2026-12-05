package com.marketai.backend.annotation.support;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 批注 AI 建议缓存与自动分析互斥锁。
 * <p>建议缓存 TTL 24 小时，apply 时读取；锁 TTL 5 分钟，避免同一条批注并发触发重复 AI 评论。</p>
 */
@Component
@RequiredArgsConstructor
public class AnnotationSuggestionCache {

    private static final String SUGGESTION_KEY_PREFIX = "annotation:suggestion:";
    private static final String LOCK_KEY_PREFIX = "annotation:ai:lock:";

    private static final Duration SUGGESTION_TTL = Duration.ofHours(24);
    private static final Duration LOCK_TTL = Duration.ofMinutes(5);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    /**
     * 保存建议快照，TTL 24 小时。
     */
    public void save(Long annotationId, CachedSuggestion suggestion) {
        try {
            redisTemplate.opsForValue().set(suggestionKey(annotationId),
                    objectMapper.writeValueAsString(suggestion), SUGGESTION_TTL);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("AI 建议缓存序列化失败", e);
        }
    }

    /**
     * 读取建议快照；不存在或内容损坏返回 null。
     */
    public CachedSuggestion get(Long annotationId) {
        String json = redisTemplate.opsForValue().get(suggestionKey(annotationId));
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, CachedSuggestion.class);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /**
     * 删除建议快照。
     */
    public void evict(Long annotationId) {
        redisTemplate.delete(suggestionKey(annotationId));
    }

    /**
     * 尝试获取自动分析锁（SET NX EX 5 分钟）。
     */
    public boolean tryLock(Long annotationId) {
        Boolean acquired = redisTemplate.opsForValue()
                .setIfAbsent(lockKey(annotationId), "1", LOCK_TTL);
        return Boolean.TRUE.equals(acquired);
    }

    /**
     * 释放自动分析锁；无论成功失败都由调用方在 finally 中执行。
     */
    public void releaseLock(Long annotationId) {
        redisTemplate.delete(lockKey(annotationId));
    }

    private String suggestionKey(Long annotationId) {
        return SUGGESTION_KEY_PREFIX + annotationId;
    }

    private String lockKey(Long annotationId) {
        return LOCK_KEY_PREFIX + annotationId;
    }
}
