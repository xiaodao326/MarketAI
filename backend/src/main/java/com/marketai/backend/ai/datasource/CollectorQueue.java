package com.marketai.backend.ai.datasource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.entity.TrendData;
import com.marketai.backend.mapper.TrendDataMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 趋势数据队列
 * Producer: enqueue() 将 TrendDataPoint 序列化后 push 到 Redis List
 * Consumer: 每 30 秒批量 pop 最多 100 条, 通过 INSERT IGNORE 批量写入 MySQL
 *
 * Redis key: queue:trend_data
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CollectorQueue {

    private static final String QUEUE_KEY = "queue:trend_data";
    private static final int BATCH_SIZE = 100;

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final TrendDataMapper trendDataMapper;

    public void enqueue(TrendDataPoint point) {
        if (point == null) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(point);
            redisTemplate.opsForList().rightPush(QUEUE_KEY, json);
        } catch (Exception e) {
            log.warn("[队列] Redis 入队失败, 降级直写 MySQL: keyword={}, error={}", point.getKeyword(), e.getMessage());
            persistDirectly(List.of(toEntity(point)));
        }
    }

    @Scheduled(fixedDelay = 5_000)
    public void consume() {
        List<String> batch = new ArrayList<>(BATCH_SIZE);
        try {
            for (int i = 0; i < BATCH_SIZE; i++) {
                String item = redisTemplate.opsForList().leftPop(QUEUE_KEY);
                if (item == null) break;
                batch.add(item);
            }
        } catch (Exception e) {
            log.debug("[队列] Redis 不可用, 跳过本次消费轮询: {}", e.getMessage());
            return;
        }
        if (batch.isEmpty()) return;

        log.debug("[队列] 出队 {} 条, 开始批量写入", batch.size());

        List<TrendData> entities = batch.stream()
                .map(json -> {
                    try {
                        TrendDataPoint p = objectMapper.readValue(json, TrendDataPoint.class);
                        return toEntity(p);
                    } catch (Exception e) {
                        log.error("[队列] 反序列化失败: {}", e.getMessage());
                        return null;
                    }
                })
                .filter(Objects::nonNull)
                .toList();

        persistDirectly(entities);
    }

    private TrendData toEntity(TrendDataPoint p) {
        return TrendData.builder()
                .projectId(p.getProjectId())
                .keyword(p.getKeyword())
                .source(p.getSource())
                .sourceId(p.getSourceId())
                .metricType(p.getMetricType())
                .value(p.getValue())
                .dataDate(p.getDataDate())
                .rawData(p.getRawData())
                .confidence(p.getConfidence())
                .createdAt(LocalDateTime.now())
                .build();
    }

    private void persistDirectly(List<TrendData> entities) {
        if (entities == null || entities.isEmpty()) {
            return;
        }
        try {
            trendDataMapper.insertIgnoreBatch(entities);
            log.info("[队列] 批量写入完成: {} 条趋势数据", entities.size());
            evictDashboardCaches(entities);
        } catch (Exception e) {
            log.error("[队列] 批量写入失败: {}", e.getMessage(), e);
        }
    }

    /**
     * 数据落库后清理受影响项目的仪表盘缓存。
     *
     * <p>仪表盘缓存 TTL 为 10 分钟；新项目首次采集或定时补数后若不清缓存，用户会继续
     * 看到采集前缓存的 0 值。缓存清理失败只记日志，不影响数据写入。</p>
     */
    private void evictDashboardCaches(List<TrendData> entities) {
        Set<Long> projectIds = entities.stream()
                .map(TrendData::getProjectId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        for (Long projectId : projectIds) {
            try {
                Set<String> keys = redisTemplate.keys("dashboard:" + projectId + ":*");
                if (keys != null && !keys.isEmpty()) {
                    redisTemplate.delete(keys);
                }
            } catch (Exception e) {
                log.warn("[队列] 清理仪表盘缓存失败: projectId={}, error={}",
                        projectId, e.getMessage());
            }
        }
    }
}
