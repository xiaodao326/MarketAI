package com.marketai.backend.board.controller;

import com.marketai.backend.board.dto.CreateCommentRequest;
import com.marketai.backend.board.service.BoardCommentService;
import com.marketai.backend.board.vo.BoardCommentVO;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.User;
import com.marketai.backend.security.RequireRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 看板评论 V2 接口：查询与创建任务评论。
 */
@RestController
@RequestMapping("/api/v2/board")
@RequiredArgsConstructor
@Tag(name = "看板评论", description = "看板任务评论与 @ 提及")
public class BoardCommentController {

    private final BoardCommentService boardCommentService;

    @GetMapping("/tasks/{taskId}/comments")
    @RequireRole(Role.VIEWER)
    @Operation(summary = "查询任务评论", description = "按创建时间升序返回评论及作者、被提及用户")
    public Result<List<BoardCommentVO>> listComments(@PathVariable Long taskId) {
        return Result.success(boardCommentService.list(taskId));
    }

    @PostMapping("/tasks/{taskId}/comments")
    @RequireRole(Role.EDITOR)
    @Operation(summary = "创建任务评论", description = "保存 Markdown 原文，解析 @ 提及并广播评论/提及事件")
    public Result<BoardCommentVO> createComment(@AuthenticationPrincipal User user,
                                                @PathVariable Long taskId,
                                                @Valid @RequestBody CreateCommentRequest request) {
        return Result.success(boardCommentService.create(user.getId(), taskId, request));
    }
}
