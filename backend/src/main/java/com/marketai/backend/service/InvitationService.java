package com.marketai.backend.service;

import com.marketai.backend.dto.team.InviteMembersRequest;
import com.marketai.backend.vo.team.InvitationPreviewVO;
import com.marketai.backend.vo.team.InvitationVO;
import com.marketai.backend.vo.team.InviteResultVO;
import com.marketai.backend.vo.team.TeamVO;

import java.util.List;

/**
 * 团队邀请: 批量邀请、列表、撤销、公开预览、接受与过期清理。
 */
public interface InvitationService {

    /** 批量邀请 1-20 个邮箱, 每个邮箱独立返回成功/失败结果。 */
    List<InviteResultVO> invite(Long userId, Long teamId, InviteMembersRequest request);

    /** 团队邀请列表, 仅 admin。 */
    List<InvitationVO> list(Long userId, Long teamId);

    /** 撤销 pending 邀请并把对应 invited 成员置为 removed。 */
    void revoke(Long userId, Long teamId, Long invitationId);

    /** 公开预览邀请信息, 不存在返回 8006。 */
    InvitationPreviewVO preview(String token);

    /** 登录用户接受邀请, 成功返回团队成员视角的 TeamVO。 */
    TeamVO accept(Long userId, String token);

    /** 每日清理过期 pending 邀请。 */
    void expirePending();
}
