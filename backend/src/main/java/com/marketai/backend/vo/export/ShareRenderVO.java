package com.marketai.backend.vo.export;

import com.marketai.backend.dto.report.CoverConfig;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.dto.report.ReportSettings;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 报告分享页渲染结果；不包含任何编辑字段（用户、token、密码哈希等）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShareRenderVO {

    private Long id;

    private String title;

    private String description;

    private CoverConfig coverConfig;

    private ReportSettings settings;

    private List<ReportBlock> blocks;

    /** 分享权限，本阶段固定为 view */
    private String permission;

    private Integer version;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /** 分享页水印文案 */
    private String watermark;
}
