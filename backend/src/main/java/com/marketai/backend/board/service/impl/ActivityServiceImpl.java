package com.marketai.backend.board.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.board.entity.ActivityLog;
import com.marketai.backend.board.event.BoardActivityEvent;
import com.marketai.backend.board.mapper.ActivityLogMapper;
import com.marketai.backend.board.service.ActivityService;
import com.marketai.backend.board.vo.ActivityLogVO;
import com.marketai.backend.board.vo.BoardUserVO;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.security.TeamAccessService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 看板活动流服务实现。
 * <p>监听器在事务提交后异步调用 {@link #record} 落库；查询按 id 游标倒序分页，
 * metadata 以 JSON 字符串存储、由 ObjectMapper 解析。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ActivityServiceImpl implements ActivityService {

    /** 单页最大条数 */
    private static final int MAX_LIMIT = 100;

    private static final String DEFAULT_ENTITY_TYPE = "task";

    private static final String ACTOR_TYPE_USER = "user";

    private final ActivityLogMapper activityLogMapper;
    private final UserMapper userMapper;
    private final TeamAccessService teamAccessService;
    private final ObjectMapper objectMapper;

    @Override
    public ActivityLogVO record(BoardActivityEvent event) {
        String entityType = StringUtils.hasText(event.getEntityType())
                ? event.getEntityType()
                : DEFAULT_ENTITY_TYPE;
        String actorType = StringUtils.hasText(event.getActorType())
                ? event.getActorType()
                : ACTOR_TYPE_USER;

        ActivityLog log = ActivityLog.builder()
                .teamId(event.getTeamId())
                .userId(event.getActorUserId())
                .actorType(actorType)
                .action(event.getAction())
                .entityType(entityType)
                .entityId(event.getEntityId())
                .metadata(writeMetadata(event.getMetadata()))
                .createdAt(LocalDateTime.now())
                .build();
        activityLogMapper.insert(log);

        // 真实用户活动需要回填操作者信息，供活动流与后续 WebSocket 推送使用
        User actor = null;
        if (ACTOR_TYPE_USER.equals(actorType) && event.getActorUserId() != null) {
            actor = userMapper.selectById(event.getActorUserId());
        }
        return toVO(log, actor, event.getMetadata());
    }

    @Override
    public List<ActivityLogVO> list(Long teamId, int limit, Long beforeId,
                                    String entityType, Long entityId) {
        // 查看活动流至少需要 viewer
        teamAccessService.requireTeamRole(teamId, Role.VIEWER);

        List<ActivityLog> logs = activityLogMapper.selectFeed(
                teamId, entityType, entityId, beforeId, normalizeLimit(limit));
        if (logs == null || logs.isEmpty()) {
            return List.of();
        }

        // 批量加载操作者，避免逐条查询
        Set<Long> userIds = logs.stream()
                .map(ActivityLog::getUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, User> users = loadUsers(userIds);

        List<ActivityLogVO> result = new ArrayList<>(logs.size());
        for (ActivityLog log : logs) {
            result.add(toVO(log, users.get(log.getUserId()), parseMetadata(log.getMetadata())));
        }
        return result;
    }

    /**
     * 将 limit 截断到 1..100，调用方未传时由 Controller 传入默认值 20。
     */
    private int normalizeLimit(int limit) {
        if (limit < 1) {
            return 1;
        }
        return Math.min(limit, MAX_LIMIT);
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
     * 序列化 metadata；失败只记 WARN 并存 null，活动落库不能因此失败。
     */
    private String writeMetadata(Map<String, Object> metadata) {
        if (metadata == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(metadata);
        } catch (JsonProcessingException e) {
            log.warn("活动 metadata 序列化失败，按 null 存储: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 解析 metadata JSON；非法内容按空 Map 处理。
     */
    private Map<String, Object> parseMetadata(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(json,
                    new TypeReference<Map<String, Object>>() {
                    });
            return parsed == null ? Map.of() : parsed;
        } catch (JsonProcessingException e) {
            log.warn("活动 metadata 解析失败，按空对象返回: {}", e.getMessage());
            return Map.of();
        }
    }

    private ActivityLogVO toVO(ActivityLog log, User actor, Map<String, Object> metadata) {
        return ActivityLogVO.builder()
                .id(log.getId())
                .teamId(log.getTeamId())
                .actorId(log.getUserId())
                .actor(toUserVO(actor))
                .actorType(log.getActorType())
                .action(log.getAction())
                .entityType(log.getEntityType())
                .entityId(log.getEntityId())
                .metadata(metadata)
                .createdAt(log.getCreatedAt())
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
