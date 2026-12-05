package com.marketai.backend.board.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDate;

/**
 * 创建看板任务请求。
 * <p>status/category/priority 可空，服务端分别回退为 todo/research/normal。</p>
 */
@Schema(description = "创建看板任务请求")
@Data
public class CreateBoardTaskRequest {

    @NotNull(message = "项目 ID 不能为空")
    @Schema(description = "所属项目 ID")
    private Long projectId;

    @NotBlank(message = "任务标题不能为空")
    @Size(max = 200, message = "任务标题最长200个字符")
    @Schema(description = "任务标题", example = "梳理竞品定价策略")
    private String title;

    @Schema(description = "任务描述，前端 TipTap 输出的 HTML")
    private String description;

    @Schema(description = "状态: todo/in_progress/review/done，默认 todo")
    private String status;

    @Schema(description = "分类: research/competitor/persona/strategy/report/tech/custom，默认 research")
    private String category;

    @Schema(description = "优先级: low/normal/high/urgent，默认 normal")
    private String priority;

    @Schema(description = "负责人用户 ID")
    private Long assigneeId;

    @Schema(description = "截止日期")
    private LocalDate dueDate;

    @Schema(description = "是否 AI 辅助生成")
    private Boolean aiAssisted;

    @Schema(description = "父任务 ID（仅允许一层父子关系）")
    private Long parentTaskId;

    @Schema(description = "关联报告 ID")
    private Long relatedReportId;

    @Schema(description = "关联用户画像 ID")
    private Long relatedPersonaId;

    @Schema(description = "关联竞品 ID")
    private Long relatedCompetitorId;
}
