package com.marketai.backend.dto.report;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 更新报告请求；报告归属的项目不可修改，因此请求体不包含 projectId。
 * <p>未传（null）的字段不修改；templateCode、description 传空字符串清空；blocks 传空数组清空。</p>
 */
@Data
public class UpdateReportRequest {

    @Size(min = 1, max = 200, message = "报告标题长度应为1-200个字符")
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
