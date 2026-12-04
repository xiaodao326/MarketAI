package com.marketai.backend.controller;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.dto.team.AcceptInvitationRequest;
import com.marketai.backend.entity.User;
import com.marketai.backend.service.InvitationService;
import com.marketai.backend.vo.team.InvitationPreviewVO;
import com.marketai.backend.vo.team.TeamVO;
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

/**
 * 邀请公开预览与接受接口 (v2)。
 * 预览无需登录; 接受需要登录并按登录邮箱与邀请邮箱匹配。
 */
@RestController
@RequestMapping("/api/v2/invitations")
@RequiredArgsConstructor
@Tag(name = "团队邀请", description = "邀请预览与接受")
public class InvitationController {

    private final InvitationService invitationService;

    @GetMapping("/{token}")
    @Operation(summary = "邀请预览 (公开)")
    public Result<InvitationPreviewVO> preview(@PathVariable String token) {
        return Result.success(invitationService.preview(token));
    }

    @PostMapping("/accept")
    @Operation(summary = "接受邀请 (需登录)")
    public Result<TeamVO> accept(@AuthenticationPrincipal User user,
                                 @Valid @RequestBody AcceptInvitationRequest request) {
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
        return Result.success(invitationService.accept(user.getId(), request.getToken()));
    }
}
