package com.marketai.backend.annotation.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 批注 AI 结构化结果，由共识分析与建议生成 Prompt 共同返回。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class AnnotationAiResult {

    /** 讨论是否已达成明确共识（手动建议不关心该字段） */
    private Boolean consensus;

    /** 判断理由 */
    private String reason;

    /** 给讨论者的 Markdown 建议文本 */
    private String suggestion;

    /** 修改后的 block 内容（rich_text 为 HTML，ai_insight 为纯文本） */
    private String modifiedContent;
}
