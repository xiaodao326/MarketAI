package com.marketai.backend.annotation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.annotation.entity.Annotation;
import com.marketai.backend.annotation.entity.AnnotationComment;
import com.marketai.backend.annotation.event.AnnotationCommentCreatedEvent;
import com.marketai.backend.annotation.event.AnnotationEvent;
import com.marketai.backend.annotation.event.AnnotationEventPublisher;
import com.marketai.backend.annotation.mapper.AnnotationCommentMapper;
import com.marketai.backend.annotation.service.AnnotationAccessService;
import com.marketai.backend.annotation.service.AnnotationCommentService;
import com.marketai.backend.annotation.vo.AnnotationCommentVO;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.common.mention.MentionParser;
import com.marketai.backend.common.vo.UserBriefVO;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.TeamMemberMapper;
import com.marketai.backend.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 批注评论服务实现。
 * <p>评论保存 Markdown 原文；@ 提及只解析报告所属团队的 active 成员，
 * {@code mentioned_users} 保存全部解析结果（含作者），mention 事件的通知列表排除作者。
 * 创建评论始终发布 {@link AnnotationCommentCreatedEvent} 供自动 AI 分析；
 * 只有 {@code notify=true} 时才广播 comment_added/mention，避免首条评论重复通知。</p>
 * <p>本服务独立加载批注与报告，不依赖 {@link com.marketai.backend.annotation.service.AnnotationService}，
 * 避免与批注服务互相依赖。</p>
 */
@Service
@RequiredArgsConstructor
public class AnnotationCommentServiceImpl implements AnnotationCommentService {

    /** 评论内容最大长度 */
    private static final int CONTENT_MAX_LENGTH = 5000;

    private final AnnotationCommentMapper commentMapper;
    private final AnnotationAccessService annotationAccessService;
    private final TeamMemberMapper teamMemberMapper;
    private final UserMapper userMapper;
    private final ReportMapper reportMapper;
    private final AnnotationEventPublisher eventPublisher;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final MentionParser mentionParser;
    private final ObjectMapper objectMapper;

    @Override
    @Transactional
    public AnnotationCommentVO create(Long userId, Long annotationId, String content, boolean notify) {
        Annotation annotation = annotationAccessService.requireAnnotation(annotationId);
        // 评论属于讨论行为，viewer 即可参与
        Report report = annotationAccessService.requireReport(annotation.getReportId(), Role.VIEWER);
        String normalized = normalizeContent(content);

        // 只在报告所属团队的 active 成员中解析 @ 提及
        List<TeamMember> members = activeMembers(report.getTeamId());
        Set<Long> memberUserIds = new HashSet<>();
        for (TeamMember member : members) {
            if (member.getUserId() != null) {
                memberUserIds.add(member.getUserId());
            }
        }
        Map<Long, User> users = loadUsers(memberUserIds);
        List<Long> mentionIds = mentionParser.parse(normalized, members, users);

        // 插入前显式赋值，保证 POST 响应与其他客户端经 WS 收到的时间戳非空
        LocalDateTime now = LocalDateTime.now();
        AnnotationComment comment = AnnotationComment.builder()
                .annotationId(annotationId)
                .userId(userId)
                .content(normalized)
                .mentionedUsers(writeMentionIds(mentionIds))
                .aiGenerated(false)
                .createdAt(now)
                .updatedAt(now)
                .build();
        commentMapper.insert(comment);

        User author = users.get(userId);
        if (author == null) {
            // 理论上作者一定是 active 成员，兜底查询避免作者信息缺失
            author = userMapper.selectById(userId);
        }
        AnnotationCommentVO vo = toVO(comment, mentionIds, users, author);

        if (notify) {
            // 评论事件广播完整评论；提及事件仅通知他人
            publish(annotation, report.getTeamId(), userId, "comment_added", vo, null);
            List<Long> notifyUserIds = mentionIds.stream()
                    .filter(id -> !Objects.equals(id, userId))
                    .toList();
            if (!notifyUserIds.isEmpty()) {
                publish(annotation, report.getTeamId(), userId, "mention", vo, notifyUserIds);
            }
        }

        // 自动 AI 共识分析依赖该事件；AI 评论由 Task 4 走独立入口，不发布本事件
        applicationEventPublisher.publishEvent(AnnotationCommentCreatedEvent.builder()
                .annotationId(annotationId)
                .build());
        return vo;
    }

    @Override
    @Transactional
    public AnnotationCommentVO createAiComment(Long userId, Long annotationId, String content) {
        Annotation annotation = annotationAccessService.requireAnnotation(annotationId);
        String normalized = content == null ? "" : content.trim();
        if (normalized.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
        // 评论列长度为 5000；AI 输出超长时截断，避免整条建议写入失败
        if (normalized.length() > CONTENT_MAX_LENGTH) {
            normalized = normalized.substring(0, CONTENT_MAX_LENGTH);
        }

        LocalDateTime now = LocalDateTime.now();
        AnnotationComment comment = AnnotationComment.builder()
                .annotationId(annotationId)
                .userId(userId)
                .content(normalized)
                .mentionedUsers(null)
                .aiGenerated(true)
                .createdAt(now)
                .updatedAt(now)
                .build();
        commentMapper.insert(comment);

        User author = userId == null ? null : userMapper.selectById(userId);
        AnnotationCommentVO vo = toVO(comment, List.of(), Map.of(), author);

        // AI 评论只广播 ai_comment_added；不发布 AnnotationCommentCreatedEvent，避免递归触发自动分析
        Report report = reportMapper.selectById(annotation.getReportId());
        publish(annotation, report == null ? null : report.getTeamId(), userId,
                "ai_comment_added", vo, null);
        return vo;
    }

    @Override
    @Transactional
    public AnnotationCommentVO update(Long userId, Long annotationId, Long commentId, String content) {
        Annotation annotation = annotationAccessService.requireAnnotation(annotationId);
        AnnotationComment comment = requireComment(annotationId, commentId);
        requireNotAiGenerated(comment);
        Report report = requireModifyPermission(annotation, comment, userId);
        String normalized = normalizeContent(content);

        // 内容变化后重新解析 @ 提及，保持 mentioned_users 与实际内容一致
        List<TeamMember> members = activeMembers(report.getTeamId());
        Set<Long> memberUserIds = new HashSet<>();
        for (TeamMember member : members) {
            if (member.getUserId() != null) {
                memberUserIds.add(member.getUserId());
            }
        }
        Map<Long, User> users = loadUsers(memberUserIds);
        List<Long> mentionIds = mentionParser.parse(normalized, members, users);

        comment.setContent(normalized);
        comment.setMentionedUsers(writeMentionIds(mentionIds));
        comment.setUpdatedAt(LocalDateTime.now());
        commentMapper.updateById(comment);

        // 作者信息取自评论本身，admin 代为编辑时不能把 admin 当成作者返回
        AnnotationCommentVO vo = toVO(comment, mentionIds, users,
                userMapper.selectById(comment.getUserId()));
        // 编辑不广播 mention 事件，避免重复通知；只通知评论已更新
        publish(annotation, report.getTeamId(), userId, "comment_updated", vo, null);
        return vo;
    }

    @Override
    @Transactional
    public void delete(Long userId, Long annotationId, Long commentId) {
        Annotation annotation = annotationAccessService.requireAnnotation(annotationId);
        AnnotationComment comment = requireComment(annotationId, commentId);
        requireNotAiGenerated(comment);
        Report report = requireModifyPermission(annotation, comment, userId);

        commentMapper.deleteById(commentId);
        Map<String, Object> data = new HashMap<>();
        data.put("id", commentId);
        data.put("annotationId", annotationId);
        publish(annotation, report.getTeamId(), userId, "comment_deleted", data, null);
    }

    /**
     * 加载评论并校验其属于指定批注，不存在或不属于返回 7016。
     */
    private AnnotationComment requireComment(Long annotationId, Long commentId) {
        AnnotationComment comment = commentId == null ? null : commentMapper.selectById(commentId);
        if (comment == null || !Objects.equals(comment.getAnnotationId(), annotationId)) {
            throw new BusinessException(ResultCode.ANNOTATION_COMMENT_NOT_FOUND);
        }
        return comment;
    }

    /**
     * AI 生成的建议评论属于系统产物，任何用户都不能编辑或删除。
     */
    private void requireNotAiGenerated(AnnotationComment comment) {
        if (Boolean.TRUE.equals(comment.getAiGenerated())) {
            throw new BusinessException(ResultCode.PARAM_ERROR.getCode(), "AI 建议评论不可修改/删除");
        }
    }

    /**
     * 编辑/删除评论：作者本人按 viewer 校验团队归属，其他人必须是团队 admin。
     */
    private Report requireModifyPermission(Annotation annotation, AnnotationComment comment, Long userId) {
        Role required = Objects.equals(comment.getUserId(), userId) ? Role.VIEWER : Role.ADMIN;
        return annotationAccessService.requireReport(annotation.getReportId(), required);
    }

    /**
     * 查询团队 active 成员，null 结果按空列表处理。
     */
    private List<TeamMember> activeMembers(Long teamId) {
        List<TeamMember> members = teamMemberMapper.selectList(new LambdaQueryWrapper<TeamMember>()
                .eq(TeamMember::getTeamId, teamId)
                .eq(TeamMember::getStatus, "active"));
        return members == null ? List.of() : members;
    }

    /**
     * 评论内容 trim 后必须为 1–5000 字符。
     */
    private String normalizeContent(String content) {
        String normalized = content == null ? "" : content.trim();
        if (normalized.isEmpty() || normalized.length() > CONTENT_MAX_LENGTH) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
        return normalized;
    }

    /**
     * 批量加载用户信息，null/空集合直接返回空 Map。
     */
    private Map<Long, User> loadUsers(Collection<Long> userIds) {
        Map<Long, User> users = new HashMap<>();
        if (userIds == null || userIds.isEmpty()) {
            return users;
        }
        List<User> loaded = userMapper.selectBatchIds(userIds);
        if (loaded != null) {
            for (User user : loaded) {
                users.put(user.getId(), user);
            }
        }
        return users;
    }

    /**
     * 将提及 ID 序列化为 JSON；序列化失败属于服务端错误。
     */
    private String writeMentionIds(List<Long> ids) {
        try {
            return objectMapper.writeValueAsString(ids);
        } catch (JsonProcessingException e) {
            throw new BusinessException(ResultCode.INTERNAL_ERROR);
        }
    }

    private void publish(Annotation annotation, Long teamId, Long actorUserId, String type,
                         Object data, List<Long> mentionedUserIds) {
        eventPublisher.publish(AnnotationEvent.builder()
                .reportId(annotation.getReportId())
                .teamId(teamId)
                .annotationId(annotation.getId())
                .actorUserId(actorUserId)
                .type(type)
                .data(data)
                .mentionedUserIds(mentionedUserIds)
                .build());
    }

    private AnnotationCommentVO toVO(AnnotationComment comment, List<Long> mentionIds,
                                     Map<Long, User> users, User author) {
        List<UserBriefVO> mentionedUsers = new ArrayList<>(mentionIds.size());
        for (Long id : mentionIds) {
            UserBriefVO mentioned = toUserVO(users.get(id));
            if (mentioned != null) {
                mentionedUsers.add(mentioned);
            }
        }
        return AnnotationCommentVO.builder()
                .id(comment.getId())
                .annotationId(comment.getAnnotationId())
                .author(toUserVO(author))
                .content(comment.getContent())
                .mentionedUsers(mentionedUsers)
                .aiGenerated(Boolean.TRUE.equals(comment.getAiGenerated()))
                .createdAt(comment.getCreatedAt())
                .updatedAt(comment.getUpdatedAt())
                .build();
    }

    private UserBriefVO toUserVO(User user) {
        if (user == null) {
            return null;
        }
        return UserBriefVO.builder()
                .id(user.getId())
                .nickname(user.getNickname())
                .avatarUrl(user.getAvatarUrl())
                .build();
    }
}
