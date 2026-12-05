package com.marketai.backend.annotation.entity;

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

/**
 * 报告内联批注，锚定 report block 内的文本区间。
 * <p>selection 为 JSON 字符串，由 Service 用 ObjectMapper 手动解析。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("annotations")
public class Annotation {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long reportId;

    /** 创建者用户 ID */
    private Long userId;

    /** 报告 blocks 中的 block.id */
    private String blockId;

    /** 选区 JSON: {startOffset,endOffset,text,prefix,suffix} */
    private String selection;

    /** discussion/info */
    private String highlightType;

    /** open/resolved/converted_to_task */
    private String status;

    /** 允许更新为空（重新打开时清空解决人） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long resolvedByUserId;

    private LocalDateTime createdAt;

    /** 更新时间由数据库 ON UPDATE CURRENT_TIMESTAMP 维护 */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updatedAt;

    /** 允许更新为空（重新打开时清空解决时间） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime resolvedAt;
}
