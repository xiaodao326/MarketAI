package com.marketai.backend.board.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDate;

/**
 * 更新看板任务请求（全量覆盖）。
 * <p>title/status/category/priority/aiAssisted 必填；其余可空字段传 null 即清空。</p>
 */
@Schema(description = "更新看板任务请求")
@Data
public class UpdateBoardTaskRequest {

    @NotBlank(message = "任务标题不能为空")
    @Size(max = 200, message = "任务标题最长200个字符")
    @Schema(description = "任务标题", example = "梳理竞品定价策略")
    private String title;

    @Schema(description = "任务描述，前端 TipTap 输出的 HTML；null 表示清空")
    private String description;

    @NotBlank(message = "任务状态不能为空")
    @Schema(description = "状态: todo/in_progress/review/done")
    private String status;

    @NotBlank(message = "任务分类不能为空")
    @Schema(description = "分类: research/competitor/persona/strategy/report/tech/custom")
    private String category;

    @NotBlank(message = "任务优先级不能为空")
    @Schema(description = "优先级: low/normal/high/urgent")
    private String priority;

    @Schema(description = "负责人用户 ID；null 表示清空")
    private Long assigneeId;

    @Schema(description = "截止日期；null 表示清空")
    private LocalDate dueDate;

    @NotNull(message = "aiAssisted 不能为空")
    @Schema(description = "是否 AI 辅助生成")
    private Boolean aiAssisted;

    @Schema(description = "父任务 ID；null 表示清空")
    private Long parentTaskId;

    @Schema(description = "关联报告 ID；null 表示清空")
    private Long relatedReportId;

    @Schema(description = "关联用户画像 ID；null 表示清空")
    private Long relatedPersonaId;

    @Schema(description = "关联竞品 ID；null 表示清空")
    private Long relatedCompetitorId;
}
