package com.marketai.backend.ai.datasource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.marketai.backend.entity.TrendData;
import com.marketai.backend.mapper.TrendDataMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("趋势数据队列单元测试")
@ExtendWith(MockitoExtension.class)
class CollectorQueueTest {

    private static final String QUEUE_KEY = "queue:trend_data";

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ListOperations<String, String> listOps;

    @Mock
    private TrendDataMapper trendDataMapper;

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    private CollectorQueue queue;

    @BeforeEach
    void setUp() {
        queue = new CollectorQueue(redisTemplate, objectMapper, trendDataMapper);
    }

    @Test
    @DisplayName("出队映射 sourceId/rawData/confidence, 缺少新字段时写入 null 不抛异常")
    void shouldWriteNewColumnsEvenWhenNullable() throws Exception {
        // 含新字段的完整数据点
        Map<String, Object> full = new LinkedHashMap<>();
        full.put("projectId", 1L);
        full.put("keyword", "AI客服");
        full.put("source", "weibo");
        full.put("sourceId", 7L);
        full.put("metricType", "social_mentions");
        full.put("value", new BigDecimal("1234.00"));
        full.put("dataDate", "2026-11-30");
        full.put("rawData", "{\"title\":\"AI客服上榜\"}");
        full.put("confidence", new BigDecimal("1.00"));

        // 兼容历史数据: 不含新字段
        Map<String, Object> legacy = new LinkedHashMap<>();
        legacy.put("projectId", 2L);
        legacy.put("keyword", "AI助手");
        legacy.put("source", "baidu_index");
        legacy.put("metricType", "search_volume");
        legacy.put("value", new BigDecimal("5000.00"));
        legacy.put("dataDate", "2026-11-30");

        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(listOps.leftPop(QUEUE_KEY))
                .thenReturn(objectMapper.writeValueAsString(full), objectMapper.writeValueAsString(legacy), null);

        queue.consume();

        ArgumentCaptor<List<TrendData>> captor = ArgumentCaptor.forClass(List.class);
        verify(trendDataMapper).insertIgnoreBatch(captor.capture());

        List<TrendData> entities = captor.getValue();
        assertThat(entities).hasSize(2);

        TrendData withFields = entities.get(0);
        assertThat(withFields.getSourceId()).isEqualTo(7L);
        assertThat(withFields.getRawData()).isEqualTo("{\"title\":\"AI客服上榜\"}");
        assertThat(withFields.getConfidence()).isEqualByComparingTo("1.00");

        TrendData withoutFields = entities.get(1);
        assertThat(withoutFields.getSourceId()).isNull();
        assertThat(withoutFields.getRawData()).isNull();
        assertThat(withoutFields.getConfidence()).isNull();
    }

    @Test
    @DisplayName("数据落库后清理受影响项目的仪表盘缓存")
    void shouldEvictDashboardCacheAfterFlush() throws Exception {
        Map<String, Object> point = new LinkedHashMap<>();
        point.put("projectId", 107L);
        point.put("keyword", "AI客服");
        point.put("source", "baidu_index");
        point.put("metricType", "search_volume");
        point.put("value", new BigDecimal("100.00"));
        point.put("dataDate", "2026-12-05");

        when(redisTemplate.opsForList()).thenReturn(listOps);
        when(listOps.leftPop(QUEUE_KEY)).thenReturn(objectMapper.writeValueAsString(point), null);
        when(redisTemplate.keys("dashboard:107:*"))
                .thenReturn(Set.of("dashboard:107:metrics:7d", "dashboard:107:trend:7d:all"));

        queue.consume();

        verify(redisTemplate).delete(Set.of(
                "dashboard:107:metrics:7d", "dashboard:107:trend:7d:all"));
    }

    @Test
    @DisplayName("Redis 不可用时 enqueue 自动降级直写 MySQL，不丢数据")
    void shouldPersistDirectlyWhenRedisUnavailable() {
        when(redisTemplate.opsForList()).thenThrow(new RuntimeException("Redis down"));

        com.marketai.backend.ai.datasource.dto.TrendDataPoint point =
                com.marketai.backend.ai.datasource.dto.TrendDataPoint.builder()
                        .projectId(1L)
                        .keyword("AI客服")
                        .source("baidu_index")
                        .metricType("search_volume")
                        .value(new BigDecimal("3500.00"))
                        .dataDate(java.time.LocalDate.now())
                        .confidence(new BigDecimal("0.65"))
                        .build();

        queue.enqueue(point);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<TrendData>> captor = ArgumentCaptor.forClass(List.class);
        verify(trendDataMapper).insertIgnoreBatch(captor.capture());
        assertThat(captor.getValue()).hasSize(1);
        assertThat(captor.getValue().get(0).getKeyword()).isEqualTo("AI客服");
    }
}
