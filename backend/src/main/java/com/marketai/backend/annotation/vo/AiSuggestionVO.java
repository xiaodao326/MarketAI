package com.marketai.backend.annotation.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * AI 建议生成响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiSuggestionVO {

    /** 给讨论者的 Markdown 建议 */
    private String suggestion;

    /** 修改后的 block 内容，供 apply 前预览 */
    private String modifiedBlockContent;

    /** 同时插入的 AI 评论 */
    private AnnotationCommentVO comment;
}
