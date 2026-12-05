package com.marketai.backend.annotation.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 批注选区：相对 block 文本的字符偏移 + 文本指纹 + 前后上下文。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnnotationSelectionVO {

    private int startOffset;

    private int endOffset;

    private String text;

    /** 选中文本前的上下文，最多 32 字符 */
    private String prefix;

    /** 选中文本后的上下文，最多 32 字符 */
    private String suffix;
}
