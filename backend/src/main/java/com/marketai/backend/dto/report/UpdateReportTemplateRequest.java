package com.marketai.backend.dto.report;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 更新报告模板请求；模板编码不可修改，因此请求体不包含 code。
 */
@Data
public class UpdateReportTemplateRequest {

    @Size(min = 1, max = 100, message = "模板名称长度应为1-100个字符")
    private String name;

    private String description;

    @Min(value = 1, message = "页数不能小于1")
    @Max(value = 1000, message = "页数不能超过1000")
    private Integer pageCount;

    private List<ReportBlock> defaultBlocks;

    @Size(max = 500, message = "缩略图 URL 最长500个字符")
    private String thumbnailUrl;

    private Boolean isPremium;
}
