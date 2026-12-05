package com.marketai.backend.annotation.controller;

import com.marketai.backend.annotation.dto.CreateAnnotationCommentRequest;
import com.marketai.backend.annotation.dto.CreateAnnotationRequest;
import com.marketai.backend.annotation.dto.UpdateAnnotationRequest;
import com.marketai.backend.annotation.service.AnnotationAiService;
import com.marketai.backend.annotation.service.AnnotationCommentService;
import com.marketai.backend.annotation.service.AnnotationService;
import com.marketai.backend.annotation.vo.AiSuggestionVO;
import com.marketai.backend.annotation.vo.AnnotationCommentVO;
import com.marketai.backend.annotation.vo.AnnotationVO;
import com.marketai.backend.annotation.vo.ApplySuggestionVO;
import com.marketai.backend.annotation.vo.ConvertTaskVO;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.ResultCode;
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
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 报告批注接口。
 * <p>查看/创建批注与评论要求 viewer；解决/重新打开/删除批注要求 editor；
 * 评论编辑/删除的作者或 admin 校验在 Service 层完成。</p>
 */
@RestController
@RequestMapping("/api/v2")
@RequiredArgsConstructor
@Tag(name = "报告批注", description = "报告内联批注与评论")
public class AnnotationController {

    private final AnnotationService annotationService;
    private final AnnotationCommentService annotationCommentService;
    private final AnnotationAiService annotationAiService;

    @GetMapping("/reports/{reportId}/annotations")
    @RequireRole(Role.VIEWER)
    @Operation(summary = "批注列表", description = "一次返回报告的全部批注及其评论")
    public Result<List<AnnotationVO>> list(@AuthenticationPrincipal User user,
                                           @PathVariable Long reportId) {
        checkAuth(user);
        return Result.success(annotationService.list(reportId));
    }

    @PostMapping("/reports/{reportId}/annotations")
    @RequireRole(Role.VIEWER)
    @Operation(summary = "创建批注", description = "校验 blockId 与选区，可选附带首条评论")
    public Result<AnnotationVO> create(@AuthenticationPrincipal User user,
                                       @PathVariable Long reportId,
                                       @Valid @RequestBody CreateAnnotationRequest request) {
        checkAuth(user);
        return Result.success(annotationService.create(user.getId(), reportId, request));
    }

    @PutMapping("/annotations/{id}")
    @RequireRole(Role.EDITOR)
    @Operation(summary = "更新批注状态", description = "仅允许 open/resolved")
    public Result<AnnotationVO> updateStatus(@AuthenticationPrincipal User user,
                                             @PathVariable Long id,
                                             @Valid @RequestBody UpdateAnnotationRequest request) {
        checkAuth(user);
        return Result.success(annotationService.updateStatus(user.getId(), id, request.getStatus()));
    }

    @PostMapping("/annotations/{id}/resolve")
    @RequireRole(Role.EDITOR)
    @Operation(summary = "标记批注已解决", description = "幂等，不重复广播事件")
    public Result<AnnotationVO> resolve(@AuthenticationPrincipal User user,
                                        @PathVariable Long id) {
        checkAuth(user);
        return Result.success(annotationService.resolve(user.getId(), id));
    }

    @DeleteMapping("/annotations/{id}")
    @RequireRole(Role.EDITOR)
    @Operation(summary = "删除批注", description = "级联删除评论")
    public Result<Void> delete(@AuthenticationPrincipal User user,
                               @PathVariable Long id) {
        checkAuth(user);
        annotationService.delete(user.getId(), id);
        return Result.success(null);
    }

    @PostMapping("/annotations/{id}/comments")
    @RequireRole(Role.VIEWER)
    @Operation(summary = "创建批注评论", description = "解析 @ 提及并广播评论/提及事件")
    public Result<AnnotationCommentVO> createComment(@AuthenticationPrincipal User user,
                                                     @PathVariable Long id,
                                                     @Valid @RequestBody CreateAnnotationCommentRequest request) {
        checkAuth(user);
        return Result.success(annotationCommentService.create(user.getId(), id,
                request.getContent(), true));
    }

    @PutMapping("/annotations/{id}/comments/{commentId}")
    @RequireRole(Role.VIEWER)
    @Operation(summary = "编辑批注评论", description = "仅作者或团队 admin")
    public Result<AnnotationCommentVO> updateComment(@AuthenticationPrincipal User user,
                                                     @PathVariable Long id,
                                                     @PathVariable Long commentId,
                                                     @Valid @RequestBody CreateAnnotationCommentRequest request) {
        checkAuth(user);
        return Result.success(annotationCommentService.update(user.getId(), id, commentId,
                request.getContent()));
    }

    @PostMapping("/annotations/{id}/ai-suggest")
    @RequireRole(Role.EDITOR)
    @Operation(summary = "生成 AI 建议", description = "调用 LLM 分析讨论并插入 AI 评论，缓存建议供应用")
    public Result<AiSuggestionVO> aiSuggest(@AuthenticationPrincipal User user,
                                            @PathVariable Long id) {
        checkAuth(user);
        return Result.success(annotationAiService.suggest(user.getId(), id));
    }

    @PostMapping("/annotations/{id}/apply-ai-suggestion")
    @RequireRole(Role.EDITOR)
    @Operation(summary = "应用 AI 建议", description = "应用缓存的建议修改报告、递增版本并写入版本快照")
    public Result<ApplySuggestionVO> applyAiSuggestion(@AuthenticationPrincipal User user,
                                                       @PathVariable Long id) {
        checkAuth(user);
        return Result.success(annotationAiService.apply(user.getId(), id));
    }

    @PostMapping("/annotations/{id}/convert-to-task")
    @RequireRole(Role.EDITOR)
    @Operation(summary = "批注转看板任务", description = "创建关联报告的看板任务并把批注置为 converted_to_task")
    public Result<ConvertTaskVO> convertToTask(@AuthenticationPrincipal User user,
                                               @PathVariable Long id) {
        checkAuth(user);
        return Result.success(annotationService.convertToTask(user.getId(), id));
    }

    @DeleteMapping("/annotations/{id}/comments/{commentId}")
    @RequireRole(Role.VIEWER)
    @Operation(summary = "删除批注评论", description = "仅作者或团队 admin")
    public Result<Void> deleteComment(@AuthenticationPrincipal User user,
                                      @PathVariable Long id,
                                      @PathVariable Long commentId) {
        checkAuth(user);
        annotationCommentService.delete(user.getId(), id, commentId);
        return Result.success(null);
    }

    private void checkAuth(User user) {
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
    }
}
