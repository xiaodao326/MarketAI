package com.marketai.backend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("report_versions")
public class ReportVersion {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long reportId;

    private Integer version;

    /** 该版本完整 blocks 快照 JSON */
    private String blocks;

    /** manual/ai/scheduled */
    private String changedBy;

    private String changeDescription;

    /** 创建者, AI/定时任务可为空 */
    private Long createdByUserId;

    private LocalDateTime createdAt;
}
