package com.marketai.backend.annotation.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 更新批注状态请求：仅允许 open/resolved。
 */
@Schema(description = "更新批注状态请求")
@Data
public class UpdateAnnotationRequest {

    @NotBlank(message = "状态不能为空")
    @Schema(description = "open/resolved")
    private String status;
}
