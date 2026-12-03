package com.marketai.backend.vo.report;

import com.marketai.backend.dto.report.ReportBlock;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 报告模板响应体。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReportTemplateVO {

    private Long id;

    private String code;

    private String name;

    private String description;

    private Integer pageCount;

    private List<ReportBlock> defaultBlocks;

    private String thumbnailUrl;

    private Boolean isPremium;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
