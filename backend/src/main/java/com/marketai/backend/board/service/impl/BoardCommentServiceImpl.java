package com.marketai.backend.board.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.board.dto.CreateCommentRequest;
import com.marketai.backend.board.entity.BoardComment;
import com.marketai.backend.board.entity.BoardTask;
import com.marketai.backend.board.event.BoardActivityEvent;
import com.marketai.backend.board.event.BoardActivityPublisher;
import com.marketai.backend.board.mapper.BoardCommentMapper;
import com.marketai.backend.board.mapper.BoardTaskMapper;
import com.marketai.backend.board.service.BoardCommentService;
import com.marketai.backend.board.support.BoardMentionParser;
import com.marketai.backend.board.vo.BoardCommentVO;
import com.marketai.backend.board.vo.BoardUserVO;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.Project;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.TeamMemberMapper;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.security.TeamAccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 看板评论服务实现。
 * <p>评论内容保存 Markdown 原文；@ 提及解析为成员 ID 后写入 {@code mentioned_users} JSON，
 * 并发布两条活动事件：评论（comment_added）与提及（mention）。</p>
 */
@Service
@RequiredArgsConstructor
public class BoardCommentServiceImpl implements BoardCommentService {

    /** 提及摘要最大长度 */
    private static final int EXCERPT_MAX_LENGTH = 100;

    /** 评论内容最大长度 */
    private static final int CONTENT_MAX_LENGTH = 5000;

    private final BoardCommentMapper commentMapper;
    private final BoardTaskMapper taskMapper;
    private final TeamMemberMapper teamMemberMapper;
    private final UserMapper userMapper;
    private final TeamAccessService teamAccessService;
    private final BoardActivityPublisher activityPublisher;
    private final BoardMentionParser mentionParser;
    private final ObjectMapper objectMapper;

    @Override
    public List<BoardCommentVO> list(Long taskId) {
        BoardTask task = requireTask(taskId);
        // 查看评论至少需要 viewer
        teamAccessService.requireProject(task.getProjectId(), Role.VIEWER);

        List<BoardComment> comments = commentMapper.selectList(new LambdaQueryWrapper<BoardComment>()
                .eq(BoardComment::getTaskId, taskId)
                .orderByAsc(BoardComment::getCreatedAt)
                .orderByAsc(BoardComment::getId));
        if (comments == null || comments.isEmpty()) {
            return List.of();
        }

        // 兜底排序，保证任何数据来源下都按 created_at、id 升序
        List<BoardComment> sorted = comments.stream()
                .sorted(Comparator.comparing(BoardComment::getCreatedAt,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(BoardComment::getId, Comparator.nullsLast(Long::compareTo)))
                .toList();

        // 一次解析全部提及 ID，再批量加载用户，避免逐条查询
        List<List<Long>> mentionedIds = new ArrayList<>();
        Set<Long> userIds = new HashSet<>();
        for (BoardComment comment : sorted) {
            List<Long> ids = parseMentionIds(comment.getMentionedUsers());
            mentionedIds.add(ids);
            if (comment.getUserId() != null) {
                userIds.add(comment.getUserId());
            }
            userIds.addAll(ids);
        }
        Map<Long, User> users = loadUsers(userIds);

        List<BoardCommentVO> result = new ArrayList<>(sorted.size());
        for (int i = 0; i < sorted.size(); i++) {
            result.add(toVO(sorted.get(i), mentionedIds.get(i), users));
        }
        return result;
    }

    @Override
    public BoardCommentVO create(Long userId, Long taskId, CreateCommentRequest request) {
        BoardTask task = requireTask(taskId);
        // 评论属于写操作，至少需要 editor
        Project project = teamAccessService.requireProject(task.getProjectId(), Role.EDITOR);

        String content = request.getContent() == null ? "" : request.getContent().trim();
        if (content.isEmpty() || content.length() > CONTENT_MAX_LENGTH) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }

        // 只在当前团队 active 成员中解析 @ 提及
        List<TeamMember> members = teamMemberMapper.selectList(new LambdaQueryWrapper<TeamMember>()
                .eq(TeamMember::getTeamId, project.getTeamId())
                .eq(TeamMember::getStatus, "active"));
        if (members == null) {
            members = List.of();
        }
        Set<Long> memberUserIds = new HashSet<>();
        for (TeamMember member : members) {
            if (member.getUserId() != null) {
                memberUserIds.add(member.getUserId());
            }
        }
        Map<Long, User> users = loadUsers(memberUserIds);
        List<Long> mentionIds = mentionParser.parse(content, members, users);

        // 插入前显式赋值，保证 POST 响应与其他客户端经 WS 收到的时间戳非空
        LocalDateTime now = LocalDateTime.now();
        BoardComment comment = BoardComment.builder()
                .taskId(taskId)
                .userId(userId)
                .content(content)
                .mentionedUsers(writeMentionIds(mentionIds))
                .createdAt(now)
                .updatedAt(now)
                .build();
        commentMapper.insert(comment);

        User author = users.get(userId);
        if (author == null) {
            // 理论上作者一定是 active 成员，兜底查询避免作者信息缺失
            author = userMapper.selectById(userId);
        }
        BoardCommentVO vo = toVO(comment, mentionIds, users, author);

        // 评论事件：活动流按任务实体留痕
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("commentId", comment.getId());
        metadata.put("taskId", taskId);
        metadata.put("title", task.getTitle());
        activityPublisher.publish(BoardActivityEvent.builder()
                .teamId(task.getTeamId())
                .projectId(task.getProjectId())
                .actorUserId(userId)
                .entityId(taskId)
                .actorType(BoardActivityPublisher.ACTOR_TYPE_USER)
                .action("commented")
                .entityType(BoardActivityPublisher.ENTITY_TYPE_TASK)
                .wsType("comment_added")
                .metadata(metadata)
                .payload(vo)
                .build());

        // 有提及才发布 mention 事件；通知列表排除作者自己
        if (!mentionIds.isEmpty()) {
            List<Long> notifyUserIds = mentionIds.stream()
                    .filter(id -> !Objects.equals(id, userId))
                    .toList();
            String excerpt = excerpt(content);
            Map<String, Object> mentionPayload = new LinkedHashMap<>();
            mentionPayload.put("taskId", taskId);
            mentionPayload.put("title", task.getTitle());
            mentionPayload.put("excerpt", excerpt);
            activityPublisher.publish(BoardActivityEvent.builder()
                    .teamId(task.getTeamId())
                    .projectId(task.getProjectId())
                    .actorUserId(userId)
                    .entityId(taskId)
                    .actorType(BoardActivityPublisher.ACTOR_TYPE_USER)
                    .action("mentioned")
                    .entityType(BoardActivityPublisher.ENTITY_TYPE_TASK)
                    .wsType("mention")
                    .mentionExcerpt(excerpt)
                    .mentionedUserIds(notifyUserIds)
                    .payload(mentionPayload)
                    .build());
        }
        return vo;
    }

    private BoardTask requireTask(Long taskId) {
        BoardTask task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new BusinessException(ResultCode.BOARD_TASK_NOT_FOUND);
        }
        return task;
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
     * 将提及 ID 数组序列化为 JSON；序列化失败属于服务端错误。
     */
    private String writeMentionIds(List<Long> ids) {
        try {
            return objectMapper.writeValueAsString(ids);
        } catch (JsonProcessingException e) {
            throw new BusinessException(ResultCode.INTERNAL_ERROR);
        }
    }

    /**
     * 解析 mentioned_users JSON；非法内容按空列表处理。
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

    /**
     * 提及摘要：折叠空白后截取前 100 个字符。
     */
    private String excerpt(String content) {
        String plain = content.replaceAll("\\s+", " ").trim();
        return plain.length() <= EXCERPT_MAX_LENGTH
                ? plain
                : plain.substring(0, EXCERPT_MAX_LENGTH);
    }

    private BoardCommentVO toVO(BoardComment comment, List<Long> mentionIds, Map<Long, User> users) {
        return toVO(comment, mentionIds, users, users.get(comment.getUserId()));
    }

    private BoardCommentVO toVO(BoardComment comment, List<Long> mentionIds,
                                Map<Long, User> users, User author) {
        List<BoardUserVO> mentionedUsers = new ArrayList<>();
        for (Long id : mentionIds) {
            BoardUserVO mentioned = toUserVO(users.get(id));
            if (mentioned != null) {
                mentionedUsers.add(mentioned);
            }
        }
        return BoardCommentVO.builder()
                .id(comment.getId())
                .taskId(comment.getTaskId())
                .author(toUserVO(author))
                .content(comment.getContent())
                .mentionedUsers(mentionedUsers)
                .createdAt(comment.getCreatedAt())
                .updatedAt(comment.getUpdatedAt())
                .build();
    }

    private BoardUserVO toUserVO(User user) {
        if (user == null) {
            return null;
        }
        return BoardUserVO.builder()
                .id(user.getId())
                .nickname(user.getNickname())
                .avatarUrl(user.getAvatarUrl())
                .build();
    }
}
