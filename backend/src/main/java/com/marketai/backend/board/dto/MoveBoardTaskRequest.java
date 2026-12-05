package com.marketai.backend.board.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 移动看板任务请求。
 * <p>newPosition 是目标列内 0 基索引；oldStatus/oldPosition 是任务当前持久化值，
 * 用于乐观锁比对，避免覆盖其他成员已完成的移动。</p>
 */
@Schema(description = "移动看板任务请求")
@Data
public class MoveBoardTaskRequest {

    @NotBlank(message = "目标状态不能为空")
    @Schema(description = "目标状态: todo/in_progress/review/done")
    private String newStatus;

    @NotNull(message = "目标位置不能为空")
    @Schema(description = "目标列内 0 基索引")
    private Integer newPosition;

    @NotBlank(message = "原状态不能为空")
    @Schema(description = "任务当前持久化状态，用于乐观锁校验")
    private String oldStatus;

    @NotNull(message = "原位置不能为空")
    @Schema(description = "任务当前持久化 position，用于乐观锁校验")
    private Integer oldPosition;
}
