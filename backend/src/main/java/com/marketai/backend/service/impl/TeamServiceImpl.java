package com.marketai.backend.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Constants;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.dto.team.CreateTeamRequest;
import com.marketai.backend.dto.team.UpdateMemberRoleRequest;
import com.marketai.backend.dto.team.UpdateTeamRequest;
import com.marketai.backend.entity.Team;
import com.marketai.backend.entity.TeamInvitation;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.TeamInvitationMapper;
import com.marketai.backend.mapper.TeamMapper;
import com.marketai.backend.mapper.TeamMemberMapper;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.security.TeamAccessService;
import com.marketai.backend.service.TeamService;
import com.marketai.backend.vo.team.TeamBrandConfig;
import com.marketai.backend.vo.team.TeamDetailVO;
import com.marketai.backend.vo.team.TeamMemberVO;
import com.marketai.backend.vo.team.TeamVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 团队服务实现。
 * owner 始终为 admin 且不可降级/移除/退出; admin 只能管理 editor/viewer, 只有 owner 能管理其他 admin。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TeamServiceImpl implements TeamService {

    private static final String STATUS_ACTIVE = "active";
    private static final String STATUS_INVITED = "invited";
    private static final String STATUS_REMOVED = "removed";
    private static final String STATUS_PENDING = "pending";
    private static final String STATUS_REVOKED = "revoked";
    private static final String DEFAULT_PLAN = "free";
    /** 默认团队名称前缀(昵称/邮箱)的最大长度, 留出 "的团队" 后缀空间 */
    private static final int DEFAULT_TEAM_NAME_BASE_MAX = 90;

    private final TeamMapper teamMapper;
    private final TeamMemberMapper teamMemberMapper;
    private final TeamInvitationMapper teamInvitationMapper;
    private final UserMapper userMapper;
    private final TeamAccessService teamAccessService;
    private final RedisTemplate<String, Object> redisTemplate;
    private final ObjectMapper objectMapper;

    @Override
    public List<TeamVO> listMyTeams(Long userId) {
        List<TeamMember> memberships = teamMemberMapper.selectList(new LambdaQueryWrapper<TeamMember>()
                .eq(TeamMember::getUserId, userId)
                .eq(TeamMember::getStatus, STATUS_ACTIVE)
                .orderByAsc(TeamMember::getId));
        List<TeamMember> activeMemberships = memberships.stream()
                .filter(member -> STATUS_ACTIVE.equals(member.getStatus()))
                .toList();
        if (activeMemberships.isEmpty()) {
            return List.of();
        }
        List<Long> teamIds = activeMemberships.stream()
                .map(TeamMember::getTeamId)
                .distinct()
                .toList();
        List<Team> teams = teamMapper.selectBatchIds(teamIds);
        if (teams == null || teams.isEmpty()) {
            return List.of();
        }
        Long activeTeamId = resolveActiveTeamId(userId, teamIds);
        return teams.stream()
                .map(team -> {
                    TeamMember membership = activeMemberships.stream()
                            .filter(member -> member.getTeamId().equals(team.getId()))
                            .findFirst()
                            .orElse(null);
                    if (membership == null) {
                        return null;
                    }
                    return toTeamVO(team, membership, activeTeamId, countActiveMembers(team.getId()));
                })
                .filter(Objects::nonNull)
                .toList();
    }

    @Override
    @Transactional
    public TeamVO create(Long userId, CreateTeamRequest request) {
        return createTeam(userId, request.getName(), request.getDescription(), request.getBrandConfig());
    }

    @Override
    public TeamDetailVO getDetail(Long userId, Long teamId) {
        TeamMember membership = teamAccessService.requireMember(teamId, userId);
        Team team = requireTeam(teamId);
        List<TeamMember> members = teamMemberMapper.selectList(new LambdaQueryWrapper<TeamMember>()
                .eq(TeamMember::getTeamId, teamId)
                .in(TeamMember::getStatus, STATUS_ACTIVE, STATUS_INVITED)
                .orderByAsc(TeamMember::getId));
        List<TeamMember> visibleMembers = members.stream()
                .filter(member -> STATUS_ACTIVE.equals(member.getStatus())
                        || STATUS_INVITED.equals(member.getStatus()))
                .toList();
        Map<Long, User> users = loadUsers(visibleMembers);
        int activeCount = (int) visibleMembers.stream()
                .filter(member -> STATUS_ACTIVE.equals(member.getStatus()))
                .count();
        // 迁移用户可能没有 Redis 激活团队, 回退到首个 active 团队, 与列表逻辑保持一致
        Long activeTeamId = readActiveTeamId(userId);
        if (activeTeamId == null) {
            activeTeamId = visibleMembers.stream()
                    .filter(member -> STATUS_ACTIVE.equals(member.getStatus()))
                    .map(TeamMember::getTeamId)
                    .findFirst()
                    .orElse(null);
        }
        TeamVO base = toTeamVO(team, membership, activeTeamId, activeCount);
        TeamDetailVO detail = new TeamDetailVO();
        BeanUtils.copyProperties(base, detail);
        detail.setMembers(visibleMembers.stream()
                .map(member -> toMemberVO(member, users.get(member.getUserId())))
                .toList());
        return detail;
    }

    @Override
    @Transactional
    public TeamVO update(Long userId, Long teamId, UpdateTeamRequest request) {
        TeamMember caller = teamAccessService.requireTeamRole(teamId, Role.ADMIN);
        Team team = requireTeam(teamId);
        if (request.getName() != null) {
            String name = request.getName().trim();
            if (name.isEmpty()) {
                throw new BusinessException(ResultCode.PARAM_ERROR);
            }
            team.setName(name);
        }
        if (request.getDescription() != null) {
            team.setDescription(request.getDescription());
        }
        if (request.getPlan() != null) {
            team.setPlan(request.getPlan());
        }
        if (request.getBrandConfig() != null) {
            team.setBrandConfig(writeBrandConfig(request.getBrandConfig()));
        }
        team.setUpdatedAt(LocalDateTime.now());
        teamMapper.updateById(team);
        return toTeamVO(team, caller, resolveActiveTeamId(userId), countActiveMembers(teamId));
    }

    @Override
    public TeamVO switchTeam(Long userId, Long teamId) {
        TeamMember membership = teamAccessService.requireMember(teamId, userId);
        Team team = requireTeam(teamId);
        setActiveTeam(userId, teamId);
        return toTeamVO(team, membership, teamId, countActiveMembers(teamId));
    }

    @Override
    @Transactional
    public void updateRole(Long userId, Long teamId, Long targetUserId, UpdateMemberRoleRequest request) {
        TeamMember caller = teamAccessService.requireTeamRole(teamId, Role.ADMIN);
        Team team = requireTeam(teamId);
        if (Objects.equals(targetUserId, team.getOwnerUserId())) {
            throw new BusinessException(ResultCode.TEAM_OWNER_IMMUTABLE);
        }
        TeamMember target = findMember(teamId, targetUserId, STATUS_ACTIVE, STATUS_INVITED);
        if (target == null) {
            throw new BusinessException(ResultCode.TEAM_MEMBER_NOT_FOUND);
        }
        // 非 owner 的 admin 不能修改另一个 admin; owner 可以
        if (Role.ADMIN == Role.fromDbValue(target.getRole())
                && !Objects.equals(caller.getUserId(), team.getOwnerUserId())) {
            throw new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN);
        }
        String newRole = roleValue(Role.fromDbValue(request.getRole()));
        target.setRole(newRole);
        teamMemberMapper.updateById(target);
        // 受邀成员尚未接受邀请, 同步更新 pending 邀请的角色, 避免接受时恢复旧角色
        if (STATUS_INVITED.equals(target.getStatus())) {
            updatePendingInvitationRole(teamId, target.getUserId(), newRole);
        }
    }

    @Override
    @Transactional
    public void removeMember(Long userId, Long teamId, Long targetUserId) {
        TeamMember caller = teamAccessService.requireTeamRole(teamId, Role.ADMIN);
        Team team = requireTeam(teamId);
        if (Objects.equals(targetUserId, team.getOwnerUserId())) {
            throw new BusinessException(ResultCode.TEAM_OWNER_IMMUTABLE);
        }
        if (Objects.equals(targetUserId, caller.getUserId())) {
            throw new BusinessException(ResultCode.TEAM_SELF_REMOVE);
        }
        TeamMember target = findMember(teamId, targetUserId, STATUS_ACTIVE, STATUS_INVITED);
        if (target == null) {
            throw new BusinessException(ResultCode.TEAM_MEMBER_NOT_FOUND);
        }
        if (Role.ADMIN == Role.fromDbValue(target.getRole())
                && !Objects.equals(caller.getUserId(), team.getOwnerUserId())) {
            throw new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN);
        }
        target.setStatus(STATUS_REMOVED);
        target.setRemovedAt(LocalDateTime.now());
        teamMemberMapper.updateById(target);
        // 移除成员时撤销其 pending 邀请, 防止通过旧邀请链接重新加入
        revokePendingInvitations(teamId, target.getUserId());
        clearActiveTeamIfMatches(targetUserId, teamId);
    }

    @Override
    @Transactional
    public void leave(Long userId, Long teamId) {
        TeamMember membership = teamAccessService.requireMember(teamId, userId);
        Team team = requireTeam(teamId);
        if (Objects.equals(userId, team.getOwnerUserId())) {
            throw new BusinessException(ResultCode.TEAM_OWNER_CANNOT_LEAVE);
        }
        membership.setStatus(STATUS_REMOVED);
        membership.setRemovedAt(LocalDateTime.now());
        teamMemberMapper.updateById(membership);
        clearActiveTeamIfMatches(userId, teamId);
    }

    @Override
    @Transactional
    public void ensureDefaultTeam(User user) {
        if (user == null || user.getId() == null) {
            return;
        }
        Long activeCount = teamMemberMapper.selectCount(new LambdaQueryWrapper<TeamMember>()
                .eq(TeamMember::getUserId, user.getId())
                .eq(TeamMember::getStatus, STATUS_ACTIVE));
        if (activeCount != null && activeCount > 0) {
            return;
        }
        String base = StringUtils.hasText(user.getNickname())
                ? user.getNickname()
                : (StringUtils.hasText(user.getEmail()) ? user.getEmail() : "我的");
        if (base.length() > DEFAULT_TEAM_NAME_BASE_MAX) {
            base = base.substring(0, DEFAULT_TEAM_NAME_BASE_MAX);
        }
        createTeam(user.getId(), base + "的团队", null, null);
    }

    /**
     * 创建团队并写入 owner 的 admin 成员关系, 同时设为激活团队。
     * 套餐固定为 free (spec §5.3), 不接受客户端指定。
     */
    private TeamVO createTeam(Long userId, String name, String description,
                              TeamBrandConfig brandConfig) {
        LocalDateTime now = LocalDateTime.now();
        Team team = Team.builder()
                .name(name)
                .description(description)
                .ownerUserId(userId)
                .plan(DEFAULT_PLAN)
                .brandConfig(writeBrandConfig(brandConfig))
                .createdAt(now)
                .updatedAt(now)
                .build();
        teamMapper.insert(team);
        TeamMember member = TeamMember.builder()
                .teamId(team.getId())
                .userId(userId)
                .role(roleValue(Role.ADMIN))
                .status(STATUS_ACTIVE)
                .joinedAt(now)
                .build();
        teamMemberMapper.insert(member);
        setActiveTeam(userId, team.getId());
        return toTeamVO(team, member, team.getId(), 1);
    }

    private Team requireTeam(Long teamId) {
        Team team = teamMapper.selectById(teamId);
        if (team == null) {
            throw new BusinessException(ResultCode.TEAM_NOT_FOUND);
        }
        return team;
    }

    private TeamMember findMember(Long teamId, Long userId, String... statuses) {
        return teamMemberMapper.selectOne(new LambdaQueryWrapper<TeamMember>()
                .eq(TeamMember::getTeamId, teamId)
                .eq(TeamMember::getUserId, userId)
                .in(TeamMember::getStatus, Arrays.asList(statuses)));
    }

    /** 撤销目标用户在该团队下所有 pending 邀请。 */
    private void revokePendingInvitations(Long teamId, Long userId) {
        List<TeamInvitation> pending = findPendingInvitations(teamId, userId);
        for (TeamInvitation invitation : pending) {
            invitation.setStatus(STATUS_REVOKED);
            teamInvitationMapper.updateById(invitation);
        }
    }

    /** 把目标用户在该团队下 pending 邀请的角色改为新角色。 */
    private void updatePendingInvitationRole(Long teamId, Long userId, String role) {
        List<TeamInvitation> pending = findPendingInvitations(teamId, userId);
        for (TeamInvitation invitation : pending) {
            invitation.setRole(role);
            teamInvitationMapper.updateById(invitation);
        }
    }

    private List<TeamInvitation> findPendingInvitations(Long teamId, Long userId) {
        User user = userMapper.selectById(userId);
        if (user == null || !StringUtils.hasText(user.getEmail())) {
            return List.of();
        }
        String email = user.getEmail().trim().toLowerCase(Locale.ROOT);
        List<TeamInvitation> pending = teamInvitationMapper.selectList(
                new LambdaQueryWrapper<TeamInvitation>()
                        .eq(TeamInvitation::getTeamId, teamId)
                        .eq(TeamInvitation::getEmail, email)
                        .eq(TeamInvitation::getStatus, STATUS_PENDING));
        return pending == null ? List.of() : pending;
    }

    private int countActiveMembers(Long teamId) {
        Long count = teamMemberMapper.selectCount(new LambdaQueryWrapper<TeamMember>()
                .eq(TeamMember::getTeamId, teamId)
                .eq(TeamMember::getStatus, STATUS_ACTIVE));
        return count == null ? 0 : count.intValue();
    }

    /**
     * 解析用户当前激活团队; Redis 值无效或不属于其成员关系时回退到首个 active 团队。
     */
    private Long resolveActiveTeamId(Long userId, List<Long> memberTeamIds) {
        Long activeTeamId = readActiveTeamId(userId);
        if (activeTeamId != null && memberTeamIds.contains(activeTeamId)) {
            return activeTeamId;
        }
        return memberTeamIds.get(0);
    }

    /**
     * 解析用户当前激活团队; Redis 缺失时回退到最早加入的 active 团队。
     */
    private Long resolveActiveTeamId(Long userId) {
        Long activeTeamId = readActiveTeamId(userId);
        if (activeTeamId != null) {
            return activeTeamId;
        }
        TeamMember first = teamMemberMapper.selectOne(new LambdaQueryWrapper<TeamMember>()
                .eq(TeamMember::getUserId, userId)
                .eq(TeamMember::getStatus, STATUS_ACTIVE)
                .orderByAsc(TeamMember::getId)
                .last("LIMIT 1"));
        return first == null ? null : first.getTeamId();
    }

    private Map<Long, User> loadUsers(List<TeamMember> members) {
        List<Long> userIds = members.stream()
                .map(TeamMember::getUserId)
                .distinct()
                .toList();
        if (userIds.isEmpty()) {
            return Map.of();
        }
        List<User> users = userMapper.selectBatchIds(userIds);
        if (users == null) {
            return Map.of();
        }
        return users.stream().collect(Collectors.toMap(User::getId, user -> user, (a, b) -> a));
    }

    private TeamVO toTeamVO(Team team, TeamMember membership, Long activeTeamId, int memberCount) {
        return TeamVO.builder()
                .id(team.getId())
                .name(team.getName())
                .description(team.getDescription())
                .ownerUserId(team.getOwnerUserId())
                .plan(team.getPlan())
                .brandConfig(readBrandConfig(team.getBrandConfig()))
                .role(membership.getRole())
                .memberCount(memberCount)
                .active(Objects.equals(team.getId(), activeTeamId))
                .createdAt(team.getCreatedAt())
                .updatedAt(team.getUpdatedAt())
                .build();
    }

    private TeamMemberVO toMemberVO(TeamMember member, User user) {
        return TeamMemberVO.builder()
                .userId(member.getUserId())
                .nickname(user == null ? null : user.getNickname())
                .email(user == null ? null : user.getEmail())
                .avatarUrl(user == null ? null : user.getAvatarUrl())
                .role(member.getRole())
                .status(member.getStatus())
                .joinedAt(member.getJoinedAt())
                .invitedAt(member.getInvitedAt())
                .build();
    }

    private String roleValue(Role role) {
        return role.name().toLowerCase(Locale.ROOT);
    }

    private String writeBrandConfig(TeamBrandConfig config) {
        if (config == null) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(config);
        } catch (JsonProcessingException e) {
            log.warn("团队品牌配置序列化失败", e);
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
    }

    private TeamBrandConfig readBrandConfig(String raw) {
        if (!StringUtils.hasText(raw)) {
            return new TeamBrandConfig();
        }
        try {
            return objectMapper.readValue(raw, TeamBrandConfig.class);
        } catch (JsonProcessingException e) {
            log.warn("团队品牌配置解析失败: {}", raw);
            return new TeamBrandConfig();
        }
    }

    private void setActiveTeam(Long userId, Long teamId) {
        redisTemplate.opsForValue().set(Constants.ACTIVE_TEAM_PREFIX + userId, String.valueOf(teamId));
    }

    private Long readActiveTeamId(Long userId) {
        Object value = redisTemplate.opsForValue().get(Constants.ACTIVE_TEAM_PREFIX + userId);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.valueOf(value.toString().trim());
        } catch (NumberFormatException e) {
            log.warn("Redis 激活团队值非法: {}", value);
            return null;
        }
    }

    private void clearActiveTeamIfMatches(Long userId, Long teamId) {
        if (Objects.equals(readActiveTeamId(userId), teamId)) {
            redisTemplate.delete(Constants.ACTIVE_TEAM_PREFIX + userId);
        }
    }
}
