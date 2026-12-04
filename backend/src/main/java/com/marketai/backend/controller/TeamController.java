package com.marketai.backend.controller;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.dto.team.CreateTeamRequest;
import com.marketai.backend.dto.team.InviteMembersRequest;
import com.marketai.backend.dto.team.UpdateMemberRoleRequest;
import com.marketai.backend.dto.team.UpdateTeamRequest;
import com.marketai.backend.entity.User;
import com.marketai.backend.security.RequireRole;
import com.marketai.backend.service.InvitationService;
import com.marketai.backend.service.TeamService;
import com.marketai.backend.vo.team.InvitationVO;
import com.marketai.backend.vo.team.InviteResultVO;
import com.marketai.backend.vo.team.TeamDetailVO;
import com.marketai.backend.vo.team.TeamVO;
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
 * 团队管理接口 (v2)。
 * 团队路径由 TeamSecurityFilter 写入团队上下文, 写操作再由 @RequireRole(ADMIN) 校验角色。
 */
@RestController
@RequestMapping("/api/v2/teams")
@RequiredArgsConstructor
@Tag(name = "团队", description = "团队 CRUD、切换与成员管理")
public class TeamController {

    private final TeamService teamService;

    private final InvitationService invitationService;

    @GetMapping
    @Operation(summary = "我的团队列表")
    public Result<List<TeamVO>> list(@AuthenticationPrincipal User user) {
        checkAuth(user);
        // 兜底: 历史用户/退出全部团队后仍能获得默认团队, 避免所有资源接口返回 8010
        teamService.ensureDefaultTeam(user);
        return Result.success(teamService.listMyTeams(user.getId()));
    }

    @PostMapping
    @Operation(summary = "创建团队")
    public Result<TeamVO> create(@AuthenticationPrincipal User user,
                                 @Valid @RequestBody CreateTeamRequest request) {
        checkAuth(user);
        return Result.success(teamService.create(user.getId(), request));
    }

    @GetMapping("/{id}")
    @Operation(summary = "团队详情")
    public Result<TeamDetailVO> detail(@AuthenticationPrincipal User user,
                                       @PathVariable Long id) {
        checkAuth(user);
        return Result.success(teamService.getDetail(user.getId(), id));
    }

    @PutMapping("/{id}")
    @RequireRole(Role.ADMIN)
    @Operation(summary = "更新团队信息")
    public Result<TeamVO> update(@AuthenticationPrincipal User user,
                                 @PathVariable Long id,
                                 @Valid @RequestBody UpdateTeamRequest request) {
        checkAuth(user);
        return Result.success(teamService.update(user.getId(), id, request));
    }

    @PostMapping("/{id}/switch")
    @Operation(summary = "切换激活团队")
    public Result<TeamVO> switchTeam(@AuthenticationPrincipal User user,
                                     @PathVariable Long id) {
        checkAuth(user);
        return Result.success(teamService.switchTeam(user.getId(), id));
    }

    @PutMapping("/{id}/members/{userId}/role")
    @RequireRole(Role.ADMIN)
    @Operation(summary = "修改成员角色")
    public Result<Void> updateRole(@AuthenticationPrincipal User user,
                                   @PathVariable Long id,
                                   @PathVariable Long userId,
                                   @Valid @RequestBody UpdateMemberRoleRequest request) {
        checkAuth(user);
        teamService.updateRole(user.getId(), id, userId, request);
        return Result.success();
    }

    @DeleteMapping("/{id}/members/{userId}")
    @RequireRole(Role.ADMIN)
    @Operation(summary = "移除成员")
    public Result<Void> removeMember(@AuthenticationPrincipal User user,
                                     @PathVariable Long id,
                                     @PathVariable Long userId) {
        checkAuth(user);
        teamService.removeMember(user.getId(), id, userId);
        return Result.success();
    }

    @PostMapping("/{id}/leave")
    @Operation(summary = "退出团队")
    public Result<Void> leave(@AuthenticationPrincipal User user,
                              @PathVariable Long id) {
        checkAuth(user);
        teamService.leave(user.getId(), id);
        return Result.success();
    }

    @PostMapping("/{id}/invitations")
    @RequireRole(Role.ADMIN)
    @Operation(summary = "批量邀请成员")
    public Result<List<InviteResultVO>> invite(@AuthenticationPrincipal User user,
                                               @PathVariable Long id,
                                               @Valid @RequestBody InviteMembersRequest request) {
        checkAuth(user);
        return Result.success(invitationService.invite(user.getId(), id, request));
    }

    @GetMapping("/{id}/invitations")
    @RequireRole(Role.ADMIN)
    @Operation(summary = "邀请列表")
    public Result<List<InvitationVO>> listInvitations(@AuthenticationPrincipal User user,
                                                      @PathVariable Long id) {
        checkAuth(user);
        return Result.success(invitationService.list(user.getId(), id));
    }

    @DeleteMapping("/{id}/invitations/{invitationId}")
    @RequireRole(Role.ADMIN)
    @Operation(summary = "撤销邀请")
    public Result<Void> revokeInvitation(@AuthenticationPrincipal User user,
                                         @PathVariable Long id,
                                         @PathVariable Long invitationId) {
        checkAuth(user);
        invitationService.revoke(user.getId(), id, invitationId);
        return Result.success();
    }

    private void checkAuth(User user) {
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
    }
}
