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
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 趋势数据队列
 * Producer: enqueue() 将 TrendDataPoint 序列化后 push 到 Redis List
 * Consumer: 每 5 秒批量 pop 最多 100 条, 通过 INSERT IGNORE 批量写入 MySQL 并刷新对应项目的仪表盘缓存
 *
 * 容错策略:
 *   - Redis 不可用时自动降级为直接写入 MySQL, 防止采集到的趋势数据静默丢失
 *   - 写入后清理受影响项目的 dashboard:{projectId}:* 缓存, 确保前端立即可见最新采集结果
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
        try {
            String json = objectMapper.writeValueAsString(point);
            redisTemplate.opsForList().rightPush(QUEUE_KEY, json);
        } catch (Exception e) {
            log.warn("[队列] Redis 入队失败, 降级直写 DB: keyword={}, error={}", point.getKeyword(), e.getMessage());
            persistImmediately(List.of(point));
        }
    }

    /** 立即批量写入 MySQL 并失效仪表盘缓存 (用于 CSV 导入或 Redis 降级) */
    public int persistImmediately(List<TrendDataPoint> points) {
        if (points == null || points.isEmpty()) return 0;
        List<TrendData> entities = points.stream()
                .filter(Objects::nonNull)
                .map(this::toEntity)
                .toList();
        return writeBatchAndEvictCache(entities);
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
            log.debug("[队列] Redis 消费跳过: {}", e.getMessage());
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

        writeBatchAndEvictCache(entities);
    }

    private TrendData toEntity(TrendDataPoint p) {
        return TrendData.builder()
                .projectId(p.getProjectId())
                .sourceId(p.getSourceId())
                .keyword(p.getKeyword())
                .source(p.getSource())
                .metricType(p.getMetricType())
                .value(p.getValue())
                .rawData(p.getRawData())
                .confidence(p.getConfidence())
                .dataDate(p.getDataDate())
                .createdAt(LocalDateTime.now())
                .build();
    }

    private int writeBatchAndEvictCache(List<TrendData> entities) {
        if (entities.isEmpty()) return 0;
        try {
            trendDataMapper.insertIgnoreBatch(entities);
            log.info("[队列] 批量写入完成: {} 条趋势数据", entities.size());
            evictDashboardCaches(entities);
            return entities.size();
        } catch (Exception e) {
            log.error("[队列] 批量写入失败: {}", e.getMessage(), e);
            return 0;
        }
    }

    /** 清理受影响项目的仪表盘缓存, 让前端刷新即可看到最新采集数据 */
    private void evictDashboardCaches(List<TrendData> entities) {
        Set<Long> projectIds = new HashSet<>();
        for (TrendData entity : entities) {
            if (entity.getProjectId() != null) {
                projectIds.add(entity.getProjectId());
            }
        }
        for (Long pid : projectIds) {
            try {
                Set<String> keys = redisTemplate.keys("dashboard:" + pid + ":*");
                if (keys != null && !keys.isEmpty()) {
                    redisTemplate.delete(keys);
                }
            } catch (Exception e) {
                log.debug("[队列] 清理仪表盘缓存失败: projectId={}, err={}", pid, e.getMessage());
            }
        }
    }
}
