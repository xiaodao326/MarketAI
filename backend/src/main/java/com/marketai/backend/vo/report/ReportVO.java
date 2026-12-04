package com.marketai.backend.vo.report;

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
 * 报告详情响应体；分享密码哈希永不返回，仅返回是否设置。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReportVO {

    private Long id;

    private Long userId;

    /** 报告归属团队 */
    private Long teamId;

    private Long projectId;

    private String title;

    private String templateCode;

    private String description;

    private CoverConfig coverConfig;

    private List<ReportBlock> blocks;

    private ReportSettings settings;

    private String status;

    private String shareToken;

    private String sharePermission;

    private Boolean hasSharePassword;

    private Integer version;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
