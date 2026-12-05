package com.marketai.backend.annotation.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 创建批注评论请求。
 */
@Schema(description = "创建批注评论请求")
@Data
public class CreateAnnotationCommentRequest {

    @NotBlank(message = "评论内容不能为空")
    @Size(min = 1, max = 5000, message = "评论内容长度应为1-5000个字符")
    @Schema(description = "Markdown 原文，支持 @昵称 提及成员")
    private String content;
}
