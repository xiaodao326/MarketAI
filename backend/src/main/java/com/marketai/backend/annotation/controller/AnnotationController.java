package com.marketai.backend.annotation.controller;

import com.marketai.backend.annotation.service.AnnotationService;
import com.marketai.backend.annotation.vo.AnnotationVO;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.User;
import com.marketai.backend.security.RequireRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 报告批注接口：查看批注线程要求当前团队 viewer 及以上。
 */
@RestController
@RequestMapping("/api/v2/reports")
@RequiredArgsConstructor
@Tag(name = "报告批注", description = "报告内联批注与评论")
public class AnnotationController {

    private final AnnotationService annotationService;

    @GetMapping("/{reportId}/annotations")
    @RequireRole(Role.VIEWER)
    @Operation(summary = "批注列表", description = "一次返回报告的全部批注及其评论")
    public Result<List<AnnotationVO>> list(@AuthenticationPrincipal User user,
                                           @PathVariable Long reportId) {
        checkAuth(user);
        return Result.success(annotationService.list(reportId));
    }

    private void checkAuth(User user) {
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
    }
}
