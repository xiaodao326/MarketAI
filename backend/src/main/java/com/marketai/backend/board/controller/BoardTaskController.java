package com.marketai.backend.board.controller;

import com.marketai.backend.board.dto.CreateBoardTaskRequest;
import com.marketai.backend.board.dto.MoveBoardTaskRequest;
import com.marketai.backend.board.dto.UpdateBoardTaskRequest;
import com.marketai.backend.board.service.BoardTaskService;
import com.marketai.backend.board.vo.BoardTaskVO;
import com.marketai.backend.board.vo.MoveTaskResultVO;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.User;
import com.marketai.backend.security.RequireRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 看板任务 V2 接口：查询、创建与更新任务。
 */
@RestController
@RequestMapping("/api/v2/board")
@RequiredArgsConstructor
@Tag(name = "看板任务", description = "项目看板任务查询与编辑")
public class BoardTaskController {

    private final BoardTaskService boardTaskService;

    @GetMapping("/tasks")
    @RequireRole(Role.VIEWER)
    @Operation(summary = "查询看板任务", description = "按项目返回 todo/in_progress/review/done 四列任务")
    public Result<Map<String, List<BoardTaskVO>>> listTasks(@RequestParam Long projectId) {
        return Result.success(boardTaskService.listGrouped(projectId));
    }

    @PostMapping("/tasks")
    @RequireRole(Role.EDITOR)
    @Operation(summary = "创建看板任务", description = "校验项目归属、负责人、父任务与关联资源后创建")
    public Result<BoardTaskVO> createTask(@AuthenticationPrincipal User user,
                                          @Valid @RequestBody CreateBoardTaskRequest request) {
        return Result.success(boardTaskService.create(user.getId(), request));
    }

    @PutMapping("/tasks/{id}")
    @RequireRole(Role.EDITOR)
    @Operation(summary = "更新看板任务", description = "全量更新任务字段，null 可空字段会被清空")
    public Result<BoardTaskVO> updateTask(@AuthenticationPrincipal User user,
                                          @PathVariable Long id,
                                          @Valid @RequestBody UpdateBoardTaskRequest request) {
        return Result.success(boardTaskService.update(user.getId(), id, request));
    }

    @PutMapping("/tasks/{id}/move")
    @RequireRole(Role.EDITOR)
    @Operation(summary = "移动看板任务", description = "乐观锁校验原状态/位置，按中值策略排序，必要时重排目标列")
    public Result<MoveTaskResultVO> moveTask(@AuthenticationPrincipal User user,
                                             @PathVariable Long id,
                                             @Valid @RequestBody MoveBoardTaskRequest request) {
        return Result.success(boardTaskService.move(user.getId(), id, request));
    }

    @DeleteMapping("/tasks/{id}")
    @RequireRole(Role.EDITOR)
    @Operation(summary = "删除看板任务", description = "硬删除任务与评论，子任务仅解绑父任务")
    public Result<Void> deleteTask(@AuthenticationPrincipal User user, @PathVariable Long id) {
        boardTaskService.delete(user.getId(), id);
        return Result.success();
    }
}
