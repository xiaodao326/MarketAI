package com.marketai.backend.annotation.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 批注选区：相对 block 文本的字符偏移 + 文本指纹 + 前后上下文。
 */
@Schema(description = "批注选区")
@Data
public class SelectionInfo {

    @Schema(description = "选区起始偏移（从 0 开始）")
    private Integer startOffset;

    @Schema(description = "选区结束偏移，必须大于起始偏移")
    private Integer endOffset;

    @Schema(description = "选中文本，最多 2000 字符")
    private String text;

    @Schema(description = "选中文本前的上下文，最多 32 字符")
    private String prefix;

    @Schema(description = "选中文本后的上下文，最多 32 字符")
    private String suffix;
}
