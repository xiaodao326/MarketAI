package com.marketai.backend.dto.report;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 创建报告模板请求。
 */
@Data
public class CreateReportTemplateRequest {

    @NotBlank(message = "模板编码不能为空")
    @Pattern(regexp = "^[a-z][a-z0-9_]{1,49}$", message = "模板编码只能是小写字母、数字和下划线，2-50位")
    private String code;

    @NotBlank(message = "模板名称不能为空")
    @Size(max = 100, message = "模板名称最长100个字符")
    private String name;

    private String description;

    @Min(value = 1, message = "页数不能小于1")
    @Max(value = 1000, message = "页数不能超过1000")
    private Integer pageCount;

    @NotNull(message = "默认内容块不能为空")
    private List<ReportBlock> defaultBlocks;

    @Size(max = 500, message = "缩略图 URL 最长500个字符")
    private String thumbnailUrl;

    private Boolean isPremium;
}
