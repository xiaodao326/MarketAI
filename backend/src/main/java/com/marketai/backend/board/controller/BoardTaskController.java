package com.marketai.backend.board.controller;

import com.marketai.backend.board.service.BoardTaskService;
import com.marketai.backend.board.vo.BoardTaskVO;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.Role;
import com.marketai.backend.security.RequireRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 看板任务 V2 接口：按项目查询任务并按状态分组。
 */
@RestController
@RequestMapping("/api/v2/board")
@RequiredArgsConstructor
@Tag(name = "看板任务", description = "项目看板任务查询")
public class BoardTaskController {

    private final BoardTaskService boardTaskService;

    @GetMapping("/tasks")
    @RequireRole(Role.VIEWER)
    @Operation(summary = "查询看板任务", description = "按项目返回 todo/in_progress/review/done 四列任务")
    public Result<Map<String, List<BoardTaskVO>>> listTasks(@RequestParam Long projectId) {
        return Result.success(boardTaskService.listGrouped(projectId));
    }
}
