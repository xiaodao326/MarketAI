package com.marketai.backend.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Constants;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.config.TeamProperties;
import com.marketai.backend.dto.team.InviteMembersRequest;
import com.marketai.backend.entity.Team;
import com.marketai.backend.entity.TeamInvitation;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.TeamInvitationMapper;
import com.marketai.backend.mapper.TeamMapper;
import com.marketai.backend.mapper.TeamMemberMapper;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.security.TeamAccessService;
import com.marketai.backend.service.InvitationService;
import com.marketai.backend.vo.team.InvitationPreviewVO;
import com.marketai.backend.vo.team.InvitationVO;
import com.marketai.backend.vo.team.InviteResultVO;
import com.marketai.backend.vo.team.TeamBrandConfig;
import com.marketai.backend.vo.team.TeamVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * 邀请服务实现。
 * 批量邀请按邮箱逐条处理, 单条业务失败只体现在返回结果中, 不影响其他邮箱。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InvitationServiceImpl implements InvitationService {

    private static final String STATUS_PENDING = "pending";
    private static final String STATUS_ACCEPTED = "accepted";
    private static final String STATUS_EXPIRED = "expired";
    private static final String STATUS_REVOKED = "revoked";
    private static final String STATUS_ACTIVE = "active";
    private static final String STATUS_INVITED = "invited";
    private static final String STATUS_REMOVED = "removed";
    private static final int TOKEN_BYTES = 32;
    private static final int TOKEN_MAX_ATTEMPTS = 3;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final TeamInvitationMapper invitationMapper;
    private final TeamMemberMapper teamMemberMapper;
    private final TeamMapper teamMapper;
    private final UserMapper userMapper;
    private final TeamAccessService teamAccessService;
    private final InvitationMailService invitationMailService;
    private final RedisTemplate<String, Object> redisTemplate;
    private final TeamProperties teamProperties;
    private final ObjectMapper objectMapper;

    @Override
    @Transactional
    public List<InviteResultVO> invite(Long userId, Long teamId, InviteMembersRequest request) {
        teamAccessService.requireTeamRole(teamId, Role.ADMIN);
        Team team = requireTeam(teamId);
        User inviter = userMapper.selectById(userId);
        // 角色先统一校验并归一化为小写, 非法值直接 400
        String role = roleValue(Role.fromDbValue(request.getRole()));
        List<InviteResultVO> results = new ArrayList<>();
        for (String rawEmail : request.getEmails()) {
            String email = rawEmail == null ? "" : rawEmail.trim().toLowerCase(Locale.ROOT);
            try {
                results.add(inviteOne(userId, team, inviter, email, role));
            } catch (BusinessException e) {
                log.warn("邀请 {} 失败: {}", email, e.getMessage());
                results.add(InviteResultVO.builder()
                        .email(email)
                        .success(false)
                        .errorCode(e.getCode())
                        .errorMessage(e.getMessage())
                        .build());
            } catch (RuntimeException e) {
                // 单条异常不阻断其他邮箱, 但仍记录错误便于排查
                log.error("邀请 {} 异常", email, e);
                results.add(InviteResultVO.builder()
                        .email(email)
                        .success(false)
                        .errorCode(ResultCode.INTERNAL_ERROR.getCode())
                        .errorMessage(ResultCode.INTERNAL_ERROR.getMessage())
                        .build());
            }
        }
        return results;
    }

    @Override
    public List<InvitationVO> list(Long userId, Long teamId) {
        teamAccessService.requireTeamRole(teamId, Role.ADMIN);
        List<TeamInvitation> invitations = invitationMapper.selectList(
                new LambdaQueryWrapper<TeamInvitation>()
                        .eq(TeamInvitation::getTeamId, teamId)
                        .orderByDesc(TeamInvitation::getCreatedAt)
                        .orderByDesc(TeamInvitation::getId));
        return invitations.stream().map(this::toInvitationVO).toList();
    }

    @Override
    @Transactional
    public void revoke(Long userId, Long teamId, Long invitationId) {
        teamAccessService.requireTeamRole(teamId, Role.ADMIN);
        TeamInvitation invitation = invitationMapper.selectById(invitationId);
        // 不属于该团队的邀请按不存在处理, 不泄露其他团队的邀请 ID
        if (invitation == null || !teamId.equals(invitation.getTeamId())) {
            throw new BusinessException(ResultCode.INVITATION_NOT_FOUND);
        }
        if (!STATUS_PENDING.equals(invitation.getStatus())) {
            return;
        }
        invitation.setStatus(STATUS_REVOKED);
        invitationMapper.updateById(invitation);
        removeInvitedMember(teamId, invitation.getEmail());
    }

    @Override
    public InvitationPreviewVO preview(String token) {
        TeamInvitation invitation = findByToken(token);
        Team team = teamMapper.selectById(invitation.getTeamId());
        if (team == null) {
            throw new BusinessException(ResultCode.INVITATION_NOT_FOUND);
        }
        return InvitationPreviewVO.builder()
                .teamName(team.getName())
                .role(invitation.getRole())
                .emailMasked(maskEmail(invitation.getEmail()))
                .status(effectiveStatus(invitation))
                .expiresAt(invitation.getExpiresAt())
                .build();
    }

    @Override
    @Transactional
    public TeamVO accept(Long userId, String token) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
        TeamInvitation invitation = findByToken(token);
        LocalDateTime now = LocalDateTime.now();
        if (STATUS_PENDING.equals(invitation.getStatus())) {
            if (invitation.getExpiresAt() != null && invitation.getExpiresAt().isBefore(now)) {
                // 过期后顺手落库, 避免等定时任务
                invitation.setStatus(STATUS_EXPIRED);
                invitationMapper.updateById(invitation);
                throw new BusinessException(ResultCode.INVITATION_EXPIRED);
            }
        } else if (STATUS_EXPIRED.equals(invitation.getStatus())) {
            throw new BusinessException(ResultCode.INVITATION_EXPIRED);
        } else {
            throw new BusinessException(ResultCode.INVITATION_ALREADY_USED);
        }
        if (!StringUtils.hasText(user.getEmail())
                || !user.getEmail().equalsIgnoreCase(invitation.getEmail())) {
            throw new BusinessException(ResultCode.INVITATION_EMAIL_MISMATCH);
        }
        Team team = requireTeam(invitation.getTeamId());
        TeamMember member = teamMemberMapper.selectOne(new LambdaQueryWrapper<TeamMember>()
                .eq(TeamMember::getTeamId, team.getId())
                .eq(TeamMember::getUserId, userId));
        if (member == null) {
            // 全新成员使用邀请中的角色
            member = TeamMember.builder()
                    .teamId(team.getId())
                    .userId(userId)
                    .role(invitation.getRole())
                    .status(STATUS_ACTIVE)
                    .joinedAt(now)
                    .build();
            teamMemberMapper.insert(member);
        } else if (!STATUS_ACTIVE.equals(member.getStatus())) {
            // 已有成员行保留当前角色: 管理员可能已在接受前修改过角色,
            // 旧邀请不应覆盖; 被移除的成员仅当仍有 pending 邀请时才能重新激活
            if (STATUS_REMOVED.equals(member.getStatus())
                    && !hasPendingInvitation(team.getId(), invitation.getEmail())) {
                throw new BusinessException(ResultCode.INVITATION_ALREADY_USED);
            }
            member.setStatus(STATUS_ACTIVE);
            member.setJoinedAt(now);
            member.setRemovedAt(null);
            teamMemberMapper.updateById(member);
        }
        invitation.setStatus(STATUS_ACCEPTED);
        invitation.setAcceptedAt(now);
        invitationMapper.updateById(invitation);
        redisTemplate.opsForValue().set(
                Constants.ACTIVE_TEAM_PREFIX + userId, String.valueOf(team.getId()));
        return toTeamVO(team, member, countActiveMembers(team.getId()));
    }

    @Override
    @Scheduled(cron = "0 30 3 * * *")
    @Transactional
    public void expirePending() {
        List<TeamInvitation> expiredInvitations = invitationMapper.selectList(
                new LambdaQueryWrapper<TeamInvitation>()
                        .eq(TeamInvitation::getStatus, STATUS_PENDING)
                        .lt(TeamInvitation::getExpiresAt, LocalDateTime.now()));
        for (TeamInvitation invitation : expiredInvitations) {
            invitation.setStatus(STATUS_EXPIRED);
            invitationMapper.updateById(invitation);
        }
        if (!expiredInvitations.isEmpty()) {
            log.info("已过期 {} 条团队邀请", expiredInvitations.size());
        }
    }

    /**
     * 处理单个邮箱的邀请: 已 active 成员返回 8011; 撤销同邮箱旧 pending; 已注册用户 upsert invited 成员。
     */
    private InviteResultVO inviteOne(Long userId, Team team, User inviter, String email, String role) {
        User registeredUser = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getEmail, email));
        TeamMember existingMember = null;
        if (registeredUser != null) {
            existingMember = teamMemberMapper.selectOne(new LambdaQueryWrapper<TeamMember>()
                    .eq(TeamMember::getTeamId, team.getId())
                    .eq(TeamMember::getUserId, registeredUser.getId()));
            if (existingMember != null && STATUS_ACTIVE.equals(existingMember.getStatus())) {
                throw new BusinessException(ResultCode.TEAM_MEMBER_EXISTS);
            }
        }

        LocalDateTime now = LocalDateTime.now();
        // 同一团队同一邮箱只保留一个 pending 邀请
        List<TeamInvitation> pendingInvitations = invitationMapper.selectList(
                new LambdaQueryWrapper<TeamInvitation>()
                        .eq(TeamInvitation::getTeamId, team.getId())
                        .eq(TeamInvitation::getEmail, email)
                        .eq(TeamInvitation::getStatus, STATUS_PENDING));
        for (TeamInvitation previous : pendingInvitations) {
            previous.setStatus(STATUS_REVOKED);
            invitationMapper.updateById(previous);
        }

        if (registeredUser != null) {
            if (existingMember == null) {
                teamMemberMapper.insert(TeamMember.builder()
                        .teamId(team.getId())
                        .userId(registeredUser.getId())
                        .role(role)
                        .status(STATUS_INVITED)
                        .invitedAt(now)
                        .build());
            } else {
                // removed 记录复用, 避免触发 (team_id,user_id) 唯一索引冲突
                existingMember.setRole(role);
                existingMember.setStatus(STATUS_INVITED);
                existingMember.setInvitedAt(now);
                existingMember.setRemovedAt(null);
                teamMemberMapper.updateById(existingMember);
            }
        }

        TeamInvitation invitation = insertInvitation(team.getId(), email, role, userId, now);
        String inviteUrl = buildInviteUrl(invitation.getToken());
        invitationMailService.sendInvitation(email, team.getName(), displayName(inviter),
                role, inviteUrl);
        return InviteResultVO.builder()
                .email(email)
                .success(true)
                .invitationId(invitation.getId())
                .inviteUrl(inviteUrl)
                .build();
    }

    /**
     * 插入邀请; token 唯一索引冲突时最多重试 3 次。
     */
    private TeamInvitation insertInvitation(Long teamId, String email, String role,
                                            Long invitedByUserId, LocalDateTime now) {
        DuplicateKeyException lastError = null;
        for (int attempt = 0; attempt < TOKEN_MAX_ATTEMPTS; attempt++) {
            TeamInvitation invitation = TeamInvitation.builder()
                    .teamId(teamId)
                    .email(email)
                    .role(role)
                    .token(generateToken())
                    .invitedByUserId(invitedByUserId)
                    .status(STATUS_PENDING)
                    .expiresAt(now.plusDays(teamProperties.getInvitationExpiryDays()))
                    .createdAt(now)
                    .build();
            try {
                invitationMapper.insert(invitation);
                return invitation;
            } catch (DuplicateKeyException e) {
                lastError = e;
                log.warn("邀请 token 冲突, 第 {} 次重试", attempt + 1);
            }
        }
        log.error("生成唯一邀请 token 失败", lastError);
        throw new BusinessException(ResultCode.INTERNAL_ERROR);
    }

    /** 32 字节随机数 Base64 URL 无填充, 固定 43 个字符。 */
    private String generateToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String buildInviteUrl(String token) {
        return teamProperties.getInviteBaseUrl() + "?token=" + token;
    }

    private TeamInvitation findByToken(String token) {
        if (!StringUtils.hasText(token)) {
            throw new BusinessException(ResultCode.INVITATION_NOT_FOUND);
        }
        TeamInvitation invitation = invitationMapper.selectOne(
                new LambdaQueryWrapper<TeamInvitation>().eq(TeamInvitation::getToken, token));
        if (invitation == null) {
            throw new BusinessException(ResultCode.INVITATION_NOT_FOUND);
        }
        return invitation;
    }

    /** 团队成员被移除后, 只有仍存在 pending 邀请时才允许通过接受邀请重新激活。 */
    private boolean hasPendingInvitation(Long teamId, String email) {
        Long count = invitationMapper.selectCount(new LambdaQueryWrapper<TeamInvitation>()
                .eq(TeamInvitation::getTeamId, teamId)
                .eq(TeamInvitation::getEmail, email)
                .eq(TeamInvitation::getStatus, STATUS_PENDING));
        return count != null && count > 0;
    }

    private void removeInvitedMember(Long teamId, String email) {
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getEmail, email));
        if (user == null) {
            return;
        }
        TeamMember member = teamMemberMapper.selectOne(new LambdaQueryWrapper<TeamMember>()
                .eq(TeamMember::getTeamId, teamId)
                .eq(TeamMember::getUserId, user.getId())
                .eq(TeamMember::getStatus, STATUS_INVITED));
        if (member != null) {
            member.setStatus(STATUS_REMOVED);
            member.setRemovedAt(LocalDateTime.now());
            teamMemberMapper.updateById(member);
        }
    }

    private Team requireTeam(Long teamId) {
        Team team = teamMapper.selectById(teamId);
        if (team == null) {
            throw new BusinessException(ResultCode.TEAM_NOT_FOUND);
        }
        return team;
    }

    private int countActiveMembers(Long teamId) {
        Long count = teamMemberMapper.selectCount(new LambdaQueryWrapper<TeamMember>()
                .eq(TeamMember::getTeamId, teamId)
                .eq(TeamMember::getStatus, STATUS_ACTIVE));
        return count == null ? 0 : count.intValue();
    }

    private InvitationVO toInvitationVO(TeamInvitation invitation) {
        return InvitationVO.builder()
                .id(invitation.getId())
                .email(invitation.getEmail())
                .role(invitation.getRole())
                .status(effectiveStatus(invitation))
                .expiresAt(invitation.getExpiresAt())
                .inviteUrl(buildInviteUrl(invitation.getToken()))
                .createdAt(invitation.getCreatedAt())
                .build();
    }

    /** pending 但已过期的邀请对外展示为 expired, 与接受时的校验保持一致。 */
    private String effectiveStatus(TeamInvitation invitation) {
        if (STATUS_PENDING.equals(invitation.getStatus())
                && invitation.getExpiresAt() != null
                && invitation.getExpiresAt().isBefore(LocalDateTime.now())) {
            return STATUS_EXPIRED;
        }
        return invitation.getStatus();
    }

    /** 邮箱脱敏: 保留首字符与域名, 如 alice@example.com → a***@example.com。 */
    private String maskEmail(String email) {
        if (!StringUtils.hasText(email)) {
            return "***";
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }

    private TeamVO toTeamVO(Team team, TeamMember member, int memberCount) {
        return TeamVO.builder()
                .id(team.getId())
                .name(team.getName())
                .description(team.getDescription())
                .ownerUserId(team.getOwnerUserId())
                .plan(team.getPlan())
                .brandConfig(readBrandConfig(team.getBrandConfig()))
                .role(member.getRole())
                .memberCount(memberCount)
                .active(true)
                .createdAt(team.getCreatedAt())
                .updatedAt(team.getUpdatedAt())
                .build();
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

    private String roleValue(Role role) {
        return role.name().toLowerCase(Locale.ROOT);
    }

    private String displayName(User user) {
        if (user == null) {
            return "管理员";
        }
        if (StringUtils.hasText(user.getNickname())) {
            return user.getNickname();
        }
        if (StringUtils.hasText(user.getEmail())) {
            return user.getEmail();
        }
        return "管理员";
    }
}
