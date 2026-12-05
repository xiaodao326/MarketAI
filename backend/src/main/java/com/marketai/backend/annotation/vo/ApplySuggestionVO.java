package com.marketai.backend.annotation.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 应用 AI 建议后的响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ApplySuggestionVO {

    /** 被修改的 block id */
    private String blockId;

    /** 应用后报告的新版本号 */
    private int version;

    /** 已置为 resolved 的批注（含评论） */
    private AnnotationVO annotation;
}
