package com.marketai.backend.dto.export;

import com.marketai.backend.dto.report.CoverConfig;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.dto.report.ReportSettings;
import com.marketai.backend.entity.Report;
import com.marketai.backend.service.report.ReportBlockValidator;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 报告导出/分享渲染快照。
 * 将 Report 实体中原始 JSON 字符串解析为结构化对象，供渲染服务使用。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReportSnapshot {

    private Long reportId;

    private Long projectId;

    private String title;

    private String description;

    private CoverConfig coverConfig;

    private ReportSettings settings;

    private List<ReportBlock> blocks;

    private Integer version;

    /** 分享 token，导出时用于在概览页输出分享链接 */
    private String shareToken;

    /**
     * 从报告实体构建快照，JSON 列统一经 {@link ReportBlockValidator} 解析与校验。
     */
    public static ReportSnapshot from(Report report, ReportBlockValidator validator) {
        if (report == null) {
            return null;
        }
        return ReportSnapshot.builder()
                .reportId(report.getId())
                .projectId(report.getProjectId())
                .title(report.getTitle())
                .description(report.getDescription())
                .coverConfig(validator.readCoverConfig(report.getCoverConfig()))
                .settings(validator.readSettings(report.getSettings()))
                .blocks(validator.parseBlocks(report.getBlocks()))
                .version(report.getVersion())
                .shareToken(report.getShareToken())
                .build();
    }
}
