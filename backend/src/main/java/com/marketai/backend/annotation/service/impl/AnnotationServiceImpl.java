package com.marketai.backend.annotation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.annotation.entity.Annotation;
import com.marketai.backend.annotation.entity.AnnotationComment;
import com.marketai.backend.annotation.mapper.AnnotationCommentMapper;
import com.marketai.backend.annotation.mapper.AnnotationMapper;
import com.marketai.backend.annotation.service.AnnotationService;
import com.marketai.backend.annotation.vo.AnnotationCommentVO;
import com.marketai.backend.annotation.vo.AnnotationSelectionVO;
import com.marketai.backend.annotation.vo.AnnotationVO;
import com.marketai.backend.common.Role;
import com.marketai.backend.common.vo.UserBriefVO;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.security.TeamAccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 报告批注服务实现。
 * <p>列表接口一次返回批注及其评论：批注按创建时间升序，评论按 annotationId 分组、
 * 作者与提及用户批量加载；selection/mentioned_users 为数据库 JSON 列，解析失败
 * 时降级为 null/空列表，避免单条脏数据导致整个列表 500。</p>
 */
@Service
@RequiredArgsConstructor
public class AnnotationServiceImpl implements AnnotationService {

    private final AnnotationMapper annotationMapper;
    private final AnnotationCommentMapper commentMapper;
    private final UserMapper userMapper;
    private final TeamAccessService teamAccessService;
    private final ObjectMapper objectMapper;

    @Override
    public List<AnnotationVO> list(Long reportId) {
        // 查看批注至少需要 viewer
        teamAccessService.requireReport(reportId, Role.VIEWER);

        List<Annotation> annotations = annotationMapper.selectList(new LambdaQueryWrapper<Annotation>()
                .eq(Annotation::getReportId, reportId)
                .orderByAsc(Annotation::getCreatedAt)
                .orderByAsc(Annotation::getId));
        if (annotations == null || annotations.isEmpty()) {
            return List.of();
        }

        // 兜底排序，保证任何数据来源下都按 created_at、id 升序
        List<Annotation> sortedAnnotations = annotations.stream()
                .sorted(Comparator.comparing(Annotation::getCreatedAt,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Annotation::getId, Comparator.nullsLast(Long::compareTo)))
                .toList();

        List<Long> annotationIds = sortedAnnotations.stream()
                .map(Annotation::getId)
                .filter(Objects::nonNull)
                .toList();

        // 一次 IN 查询取出全部评论；批注为空时上面已提前返回，不会产生空 IN
        List<AnnotationComment> comments = annotationIds.isEmpty()
                ? List.of()
                : commentMapper.selectList(new LambdaQueryWrapper<AnnotationComment>()
                        .in(AnnotationComment::getAnnotationId, annotationIds)
                        .orderByAsc(AnnotationComment::getCreatedAt)
                        .orderByAsc(AnnotationComment::getId));
        if (comments == null) {
            comments = List.of();
        }
        List<AnnotationComment> sortedComments = comments.stream()
                .sorted(Comparator.comparing(AnnotationComment::getCreatedAt,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(AnnotationComment::getId, Comparator.nullsLast(Long::compareTo)))
                .toList();

        // 一次解析全部提及 ID 与选区，同时收集需要批量加载的用户 ID
        List<AnnotationSelectionVO> selections = new ArrayList<>(sortedAnnotations.size());
        Set<Long> userIds = new LinkedHashSet<>();
        for (Annotation annotation : sortedAnnotations) {
            selections.add(parseSelection(annotation.getSelection()));
            addIfPresent(userIds, annotation.getUserId());
            addIfPresent(userIds, annotation.getResolvedByUserId());
        }
        List<List<Long>> commentMentionIds = new ArrayList<>(sortedComments.size());
        for (AnnotationComment comment : sortedComments) {
            List<Long> mentionIds = parseMentionIds(comment.getMentionedUsers());
            commentMentionIds.add(mentionIds);
            addIfPresent(userIds, comment.getUserId());
            userIds.addAll(mentionIds);
        }
        Map<Long, User> users = loadUsers(userIds);

        // 评论按批注分组，插入顺序即 created_at、id 升序
        Map<Long, List<AnnotationCommentVO>> commentsByAnnotation = new LinkedHashMap<>();
        for (int i = 0; i < sortedComments.size(); i++) {
            AnnotationComment comment = sortedComments.get(i);
            AnnotationCommentVO vo = toCommentVO(comment, commentMentionIds.get(i), users);
            commentsByAnnotation
                    .computeIfAbsent(comment.getAnnotationId(), key -> new ArrayList<>())
                    .add(vo);
        }

        List<AnnotationVO> result = new ArrayList<>(sortedAnnotations.size());
        for (int i = 0; i < sortedAnnotations.size(); i++) {
            Annotation annotation = sortedAnnotations.get(i);
            result.add(AnnotationVO.builder()
                    .id(annotation.getId())
                    .reportId(annotation.getReportId())
                    .userId(annotation.getUserId())
                    .author(toUserVO(users.get(annotation.getUserId())))
                    .blockId(annotation.getBlockId())
                    .selection(selections.get(i))
                    .highlightType(annotation.getHighlightType())
                    .status(annotation.getStatus())
                    .resolvedBy(toUserVO(users.get(annotation.getResolvedByUserId())))
                    .resolvedAt(annotation.getResolvedAt())
                    .createdAt(annotation.getCreatedAt())
                    .updatedAt(annotation.getUpdatedAt())
                    .comments(commentsByAnnotation.getOrDefault(annotation.getId(), List.of()))
                    .build());
        }
        return result;
    }

    /**
     * 批量加载用户信息，空集合直接返回空 Map。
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
     * 解析 selection JSON；非法内容降级为 null。
     */
    private AnnotationSelectionVO parseSelection(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, AnnotationSelectionVO.class);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /**
     * 解析 mentioned_users JSON；非法内容降级为空列表。
     */
    private List<Long> parseMentionIds(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<Long> ids = objectMapper.readValue(json, new TypeReference<List<Long>>() {
            });
            return ids == null ? List.of() : ids;
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    private AnnotationCommentVO toCommentVO(AnnotationComment comment, List<Long> mentionIds,
                                            Map<Long, User> users) {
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
                .author(toUserVO(users.get(comment.getUserId())))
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

    private void addIfPresent(Set<Long> target, Long value) {
        if (value != null) {
            target.add(value);
        }
    }
}
