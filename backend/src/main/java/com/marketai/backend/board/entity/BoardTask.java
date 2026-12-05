package com.marketai.backend.board.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 看板任务，归属团队下的项目。
 *
 * <p>可编辑字段允许被显式清空，因此nullable字段使用 ALWAYS 更新策略；
 * MyBatis-Plus 默认 NOT_NULL 会跳过 null，导致「清空」不生效。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("board_tasks")
public class BoardTask {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属团队 ID，创建后不可修改 */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Long teamId;

    /** 所属项目 ID，创建后不可修改 */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Long projectId;

    /** 父任务 ID，仅允许一层父子关系 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long parentTaskId;

    private String title;

    /** 前端 TipTap 输出的 HTML */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String description;

    /** todo/in_progress/review/done */
    private String status;

    /** research/competitor/persona/strategy/report/tech/custom */
    private String category;

    /** low/normal/high/urgent */
    private String priority;

    /** 负责人用户 ID，允许清空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long assigneeId;

    /** 创建者用户 ID，仅作为审计，创建后不可修改 */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Long createdByUserId;

    /** 截止日期，允许清空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDate dueDate;

    /** 同项目同状态内升序排序值，只能由 move 通过条件更新修改 */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Integer position;

    private Boolean aiAssisted;

    /** 关联报告 ID，允许清空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long relatedReportId;

    /** 关联用户画像 ID，允许清空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long relatedPersonaId;

    /** 关联竞品 ID，允许清空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long relatedCompetitorId;

    /** 完成时间，status=done 时写入，移出时清空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime completedAt;

    /** 创建时间，仅由数据库维护 */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;

    /** 更新时间，仅由数据库 ON UPDATE 维护，避免写回旧值抑制自动刷新 */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updatedAt;
}
