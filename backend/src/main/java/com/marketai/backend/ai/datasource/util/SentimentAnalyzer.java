package com.marketai.backend.ai.datasource.util;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.dto.SentimentResult;
import com.marketai.backend.ai.llm.LLMFactory;
import com.marketai.backend.ai.llm.PromptTemplate;
import com.marketai.backend.ai.llm.dto.ChatRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * App Store 评论情感分析器。
 * <p>
 * 对每个 app 的评论批量（去重、去空、单条截断 500 字符、最多 50 条）调用一次
 * {@link com.marketai.backend.ai.llm.LLMProvider#chatStructured}，避免逐条调用带来的成本与限流。
 * LLM 失败、超时或返回非法 JSON 时回退到评分映射（fallbackRating / 5.0），不阻塞采集。
 */
@Slf4j
@Component
public class SentimentAnalyzer {

    /** 单次分析最多送入的评论条数 */
    private static final int MAX_REVIEWS = 50;
    /** 单条评论最大字符数 */
    private static final int MAX_REVIEW_LENGTH = 500;
    /** 分数保留两位小数 */
    private static final int SCORE_SCALE = 2;
    private static final BigDecimal MIN_SCORE = BigDecimal.ZERO;
    private static final BigDecimal MAX_SCORE = BigDecimal.ONE;

    private static final String SYSTEM_PROMPT = "你是市场研究助手，只返回合法 JSON，不要输出任何解释。";

    private final LLMFactory llmFactory;
    /** chatStructured 内部负责解析 JSON；保留注入以便后续扩展非结构化解析 */
    private final ObjectMapper objectMapper;

    public SentimentAnalyzer(LLMFactory llmFactory, ObjectMapper objectMapper) {
        this.llmFactory = llmFactory;
        this.objectMapper = objectMapper;
    }

    /**
     * 分析评论整体情感。
     *
     * @param reviews        原始评论文本，可为 null
     * @param fallbackRating app 平均星级（1-5），LLM 不可用时按 {@code fallbackRating / 5.0} 回退
     * @return 0-1 的情感分，保留两位小数
     */
    public BigDecimal analyze(List<String> reviews, double fallbackRating) {
        List<String> cleaned = sanitize(reviews);
        if (cleaned.isEmpty()) {
            log.warn("[SentimentAnalyzer] 评论为空, 回退到评分映射: fallbackRating={}", fallbackRating);
            return fallback(fallbackRating);
        }

        try {
            String reviewsText = cleaned.stream()
                    .map(review -> "- " + review)
                    .collect(Collectors.joining("\n"));
            String userContent = PromptTemplate.load("sentiment")
                    .render(Map.of("reviews", reviewsText));

            ChatRequest request = ChatRequest.of(SYSTEM_PROMPT, userContent);
            SentimentResult result = llmFactory.getProvider()
                    .chatStructured(request, SentimentResult.class);

            if (result == null || result.getScore() == null) {
                throw new IllegalStateException("LLM 未返回有效 score");
            }
            return clampAndScale(result.getScore());
        } catch (Exception e) {
            log.warn("[SentimentAnalyzer] 情感分析失败, 回退到评分映射: fallbackRating={}, 原因={}",
                    fallbackRating, e.getMessage());
            return fallback(fallbackRating);
        }
    }

    /**
     * 去空、去重（保留首次出现顺序）、单条截断 500 字符、最多保留 50 条。
     */
    private List<String> sanitize(List<String> reviews) {
        if (reviews == null || reviews.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> cleaned = new LinkedHashSet<>();
        for (String review : reviews) {
            if (review == null || review.isBlank()) {
                continue;
            }
            String text = review.length() > MAX_REVIEW_LENGTH
                    ? review.substring(0, MAX_REVIEW_LENGTH)
                    : review;
            cleaned.add(text);
            if (cleaned.size() >= MAX_REVIEWS) {
                break;
            }
        }
        return new ArrayList<>(cleaned);
    }

    /** 回退分：平均星级映射到 0-1，再 clamp 与保留两位小数 */
    private BigDecimal fallback(double fallbackRating) {
        return clampAndScale(BigDecimal.valueOf(fallbackRating / 5.0));
    }

    /** 将分数 clamp 到 [0,1] 并保留两位小数 */
    private BigDecimal clampAndScale(BigDecimal score) {
        BigDecimal clamped = score.max(MIN_SCORE).min(MAX_SCORE);
        return clamped.setScale(SCORE_SCALE, RoundingMode.HALF_UP);
    }
}
