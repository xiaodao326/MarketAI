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
 * 报告渲染结果：blocks 的 data 已被 {@code ReportDataResolver} 填充。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReportRenderVO {

    private Long id;

    private Long projectId;

    private String title;

    private String description;

    private CoverConfig coverConfig;

    private ReportSettings settings;

    private List<ReportBlock> blocks;

    private Integer version;

    /** 分享链接，仅当报告已开启分享时由导出服务填充 */
    private String shareUrl;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
