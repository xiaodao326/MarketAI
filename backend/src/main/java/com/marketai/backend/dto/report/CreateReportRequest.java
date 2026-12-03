package com.marketai.backend.dto.report;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 创建报告请求。
 */
@Data
public class CreateReportRequest {

    @NotNull(message = "项目 ID 不能为空")
    private Long projectId;

    @NotBlank(message = "报告标题不能为空")
    @Size(max = 200, message = "报告标题最长200个字符")
    private String title;

    @Size(max = 50, message = "模板编码最长50个字符")
    private String templateCode;

    private String description;

    @Valid
    private CoverConfig coverConfig;

    private List<ReportBlock> blocks;

    @Valid
    private ReportSettings settings;

    @Pattern(regexp = "draft|published|archived", message = "报告状态只能是 draft/published/archived")
    private String status;
}
