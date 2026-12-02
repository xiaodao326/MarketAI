package com.marketai.backend.ai.datasource.dto;

import lombok.Data;

import java.math.BigDecimal;

/**
 * App Store 评论情感分析结果，由 LLM 以 JSON 形式返回。
 * score 为 0-1，越大越正面；label 为 positive / neutral / negative。
 */
@Data
public class SentimentResult {
    private BigDecimal score;
    private String label;
    private String reason;
}
