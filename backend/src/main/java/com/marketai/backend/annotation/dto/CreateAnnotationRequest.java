package com.marketai.backend.annotation.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 创建批注请求。
 */
@Schema(description = "创建批注请求")
@Data
public class CreateAnnotationRequest {

    @NotBlank(message = "blockId 不能为空")
    @Schema(description = "报告 blocks 中的 block.id")
    private String blockId;

    @Valid
    @NotNull(message = "selection 不能为空")
    @Schema(description = "选中文本的偏移与上下文")
    private SelectionInfo selection;

    @Schema(description = "高亮类型 discussion/info，默认 discussion")
    private String highlightType;

    @Size(max = 5000, message = "首条评论长度不能超过5000个字符")
    @Schema(description = "可选的首条评论，Markdown 原文")
    private String initialComment;
}
