package com.marketai.backend.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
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
@TableName("report_templates")
public class ReportTemplate {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String code;

    private String name;

    private String description;

    private Integer pageCount;

    /** 默认 blocks JSON */
    private String defaultBlocks;

    private String thumbnailUrl;

    @TableField("is_premium")
    private Boolean isPremium;

    private LocalDateTime createdAt;

    /** 更新时间由数据库 ON UPDATE CURRENT_TIMESTAMP 维护，避免 JVM 时区与数据库不一致 */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updatedAt;
}
