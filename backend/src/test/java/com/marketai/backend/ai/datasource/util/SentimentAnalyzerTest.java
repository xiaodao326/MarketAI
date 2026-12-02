package com.marketai.backend.ai.datasource.util;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.dto.SentimentResult;
import com.marketai.backend.ai.llm.LLMFactory;
import com.marketai.backend.ai.llm.LLMProvider;
import com.marketai.backend.ai.llm.dto.ChatRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("SentimentAnalyzer 单元测试")
class SentimentAnalyzerTest {

    @Mock
    private LLMFactory llmFactory;

    @Mock
    private LLMProvider provider;

    private SentimentAnalyzer analyzer;

    @BeforeEach
    void setUp() {
        analyzer = new SentimentAnalyzer(llmFactory, new ObjectMapper());
    }

    // ── 正常路径 ──────────────────────────────────────────────

    @Test
    @DisplayName("LLM 返回 0.85 — 直接使用该分数")
    void shouldReturnLlmScore() {
        mockLlmScore("0.85");

        BigDecimal score = analyzer.analyze(List.of("很好用", "界面简洁"), 3.0);

        assertThat(score).isEqualByComparingTo("0.85");
    }

    // ── 回退路径 ──────────────────────────────────────────────

    @Test
    @DisplayName("LLM 调用抛异常 — 回退 4.0/5.0 = 0.80")
    void shouldFallbackWhenLlmThrows() {
        when(llmFactory.getProvider()).thenReturn(provider);
        when(provider.chatStructured(any(ChatRequest.class), eq(SentimentResult.class)))
                .thenThrow(new RuntimeException("DeepSeek 调用失败, 已重试 3 次"));

        BigDecimal score = analyzer.analyze(List.of("一般般"), 4.0);

        assertThat(score).isEqualByComparingTo("0.80");
    }

    @Test
    @DisplayName("LLM 返回非法 JSON（解析异常）— 回退评分映射")
    void shouldFallbackWhenJsonInvalid() {
        when(llmFactory.getProvider()).thenReturn(provider);
        when(provider.chatStructured(any(ChatRequest.class), eq(SentimentResult.class)))
                .thenThrow(new RuntimeException("结构化响应解析失败: Unrecognized token"));

        BigDecimal score = analyzer.analyze(List.of("还行"), 4.0);

        assertThat(score).isEqualByComparingTo("0.80");
    }

    @Test
    @DisplayName("评论为空 — 直接回退且不调用 LLM")
    void shouldFallbackWithoutCallingLlmWhenReviewsEmpty() {
        assertThat(analyzer.analyze(List.of(), 4.0)).isEqualByComparingTo("0.80");
        assertThat(analyzer.analyze(null, 4.0)).isEqualByComparingTo("0.80");
        assertThat(analyzer.analyze(Arrays.asList("", "   ", null), 4.0)).isEqualByComparingTo("0.80");

        verifyNoInteractions(llmFactory);
    }

    @Test
    @DisplayName("LLM 返回 score 为 null — 回退评分映射")
    void shouldFallbackWhenScoreNull() {
        SentimentResult result = new SentimentResult();
        result.setLabel("neutral");
        when(llmFactory.getProvider()).thenReturn(provider);
        when(provider.chatStructured(any(ChatRequest.class), eq(SentimentResult.class)))
                .thenReturn(result);

        assertThat(analyzer.analyze(List.of("评论"), 4.0)).isEqualByComparingTo("0.80");
    }

    // ── 分数边界 ──────────────────────────────────────────────

    @Test
    @DisplayName("score 1.5 — clamp 到 1.00")
    void shouldClampUpperBound() {
        mockLlmScore("1.5");

        assertThat(analyzer.analyze(List.of("好评"), 3.0)).isEqualByComparingTo("1.00");
    }

    @Test
    @DisplayName("score -1 — clamp 到 0.00")
    void shouldClampLowerBound() {
        mockLlmScore("-1");

        assertThat(analyzer.analyze(List.of("差评"), 3.0)).isEqualByComparingTo("0.00");
    }

    // ── 评论预处理 ────────────────────────────────────────────

    @Test
    @DisplayName("评论去重、去空、单条截断 500 字符、最多 50 条")
    void shouldSanitizeReviewsBeforeCallingLlm() {
        mockLlmScore("0.5");

        String longReview = "好".repeat(600);
        List<String> reviews = new ArrayList<>();
        reviews.add("重复评论");
        reviews.add("重复评论");
        reviews.add("   ");
        reviews.add(null);
        reviews.add(longReview);
        for (int i = 0; i < 60; i++) {
            reviews.add("评论" + i);
        }

        analyzer.analyze(reviews, 3.0);

        ArgumentCaptor<ChatRequest> captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(provider).chatStructured(captor.capture(), eq(SentimentResult.class));
        String userContent = captor.getValue().getMessages().get(1).getContent();

        assertThat(userContent).containsOnlyOnce("重复评论");
        assertThat(userContent).doesNotContain("好".repeat(501));
        assertThat(userContent).contains("好".repeat(500));
        long reviewLines = userContent.lines().filter(line -> line.startsWith("- ")).count();
        assertThat(reviewLines).isEqualTo(50);
    }

    // ── 工具方法 ──────────────────────────────────────────────

    private void mockLlmScore(String score) {
        SentimentResult result = new SentimentResult();
        result.setScore(new BigDecimal(score));
        result.setLabel("positive");
        result.setReason("整体评价正面");
        when(llmFactory.getProvider()).thenReturn(provider);
        when(provider.chatStructured(any(ChatRequest.class), eq(SentimentResult.class)))
                .thenReturn(result);
    }
}
