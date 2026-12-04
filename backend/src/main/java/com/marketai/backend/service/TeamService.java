package com.marketai.backend.service;

import com.marketai.backend.dto.team.CreateTeamRequest;
import com.marketai.backend.dto.team.UpdateMemberRoleRequest;
import com.marketai.backend.dto.team.UpdateTeamRequest;
import com.marketai.backend.entity.User;
import com.marketai.backend.vo.team.TeamDetailVO;
import com.marketai.backend.vo.team.TeamVO;

import java.util.List;

/**
 * 团队与团队成员管理。
 */
public interface TeamService {

    /** 当前用户参与的 active 团队列表, 含当前激活标记。 */
    List<TeamVO> listMyTeams(Long userId);

    /** 创建团队, 创建者成为 owner/admin。 */
    TeamVO create(Long userId, CreateTeamRequest request);

    /** 团队详情 + 成员列表。 */
    TeamDetailVO getDetail(Long userId, Long teamId);

    /** 更新团队名称/描述/套餐/品牌配置。 */
    TeamVO update(Long userId, Long teamId, UpdateTeamRequest request);

    /** 切换当前激活团队。 */
    TeamVO switchTeam(Long userId, Long teamId);

    /** 修改成员角色。 */
    void updateRole(Long userId, Long teamId, Long targetUserId, UpdateMemberRoleRequest request);

    /** 移除成员。 */
    void removeMember(Long userId, Long teamId, Long targetUserId);

    /** 退出团队。 */
    void leave(Long userId, Long teamId);

    /** 无任何 active 成员关系时为新用户创建默认团队, 幂等。 */
    void ensureDefaultTeam(User user);
}
