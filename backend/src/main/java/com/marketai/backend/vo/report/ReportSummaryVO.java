package com.marketai.backend.vo.report;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 报告列表摘要响应体。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReportSummaryVO {

    private Long id;

    private Long userId;

    /** 报告归属团队 */
    private Long teamId;

    private Long projectId;

    private String title;

    private String description;

    private String templateCode;

    private String status;

    private Integer version;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
