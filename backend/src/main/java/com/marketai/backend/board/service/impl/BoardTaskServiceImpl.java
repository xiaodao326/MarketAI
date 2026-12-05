package com.marketai.backend.board.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.marketai.backend.board.entity.BoardTask;
import com.marketai.backend.board.mapper.BoardCommentMapper;
import com.marketai.backend.board.mapper.BoardTaskMapper;
import com.marketai.backend.board.service.BoardTaskService;
import com.marketai.backend.board.vo.BoardCommentCountVO;
import com.marketai.backend.board.vo.BoardTaskVO;
import com.marketai.backend.board.vo.BoardUserVO;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.security.TeamAccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 看板任务查询服务实现。
 * <p>列表一次性查询项目全部任务，在内存中统计子任务数、批量查询评论数与用户信息，
 * 避免逐任务查询造成 N+1。</p>
 */
@Service
@RequiredArgsConstructor
public class BoardTaskServiceImpl implements BoardTaskService {

    /** 看板固定列顺序 */
    private static final List<String> STATUSES = List.of("todo", "in_progress", "review", "done");

    private final BoardTaskMapper taskMapper;
    private final BoardCommentMapper commentMapper;
    private final UserMapper userMapper;
    private final TeamAccessService teamAccessService;

    @Override
    public Map<String, List<BoardTaskVO>> listGrouped(Long projectId) {
        // 项目必须属于当前团队，查看任务至少需要 viewer
        teamAccessService.requireProject(projectId, Role.VIEWER);

        List<BoardTask> tasks = taskMapper.selectList(new LambdaQueryWrapper<BoardTask>()
                .eq(BoardTask::getProjectId, projectId)
                .orderByAsc(BoardTask::getPosition)
                .orderByAsc(BoardTask::getId));
        if (tasks == null) {
            tasks = List.of();
        }

        // Mapper 查询已排序，这里再排序一次，保证任何数据来源下顺序稳定
        List<BoardTask> sorted = tasks.stream()
                .sorted(Comparator.comparing(BoardTask::getPosition, Comparator.nullsLast(Integer::compareTo))
                        .thenComparing(BoardTask::getId, Comparator.nullsLast(Long::compareTo)))
                .toList();

        Map<Long, Long> subtaskCounts = countSubtasks(sorted);
        Map<Long, Long> commentCounts = countComments(sorted);
        Map<Long, User> users = loadUsers(sorted);

        Map<String, List<BoardTaskVO>> grouped = new LinkedHashMap<>();
        for (String status : STATUSES) {
            grouped.put(status, new ArrayList<>());
        }
        for (BoardTask task : sorted) {
            BoardTaskVO vo = toVO(task, users, commentCounts, subtaskCounts);
            // 预留固定键之外的状态也不会丢失任务
            grouped.computeIfAbsent(task.getStatus(), key -> new ArrayList<>()).add(vo);
        }
        return grouped;
    }

    /**
     * 子任务数在内存中统计：parentTaskId 指向当前任务的记录数。
     */
    private Map<Long, Long> countSubtasks(List<BoardTask> tasks) {
        Map<Long, Long> counts = new HashMap<>();
        for (BoardTask task : tasks) {
            if (task.getParentTaskId() != null) {
                counts.merge(task.getParentTaskId(), 1L, Long::sum);
            }
        }
        return counts;
    }

    /**
     * 评论数通过一次聚合查询获取；任务 ID 为空时不查询，避免非法 IN ()。
     */
    private Map<Long, Long> countComments(List<BoardTask> tasks) {
        List<Long> taskIds = tasks.stream()
                .map(BoardTask::getId)
                .filter(Objects::nonNull)
                .toList();
        if (taskIds.isEmpty()) {
            return new HashMap<>();
        }
        Map<Long, Long> counts = new HashMap<>();
        List<BoardCommentCountVO> rows = commentMapper.countByTaskIds(taskIds);
        if (rows != null) {
            for (BoardCommentCountVO row : rows) {
                counts.put(row.getTaskId(), row.getCnt());
            }
        }
        return counts;
    }

    /**
     * 批量加载负责人与创建者，避免逐任务查询。
     */
    private Map<Long, User> loadUsers(List<BoardTask> tasks) {
        Set<Long> userIds = new HashSet<>();
        for (BoardTask task : tasks) {
            if (task.getAssigneeId() != null) {
                userIds.add(task.getAssigneeId());
            }
            if (task.getCreatedByUserId() != null) {
                userIds.add(task.getCreatedByUserId());
            }
        }
        if (userIds.isEmpty()) {
            // 使用可变 HashMap：后续允许以 null 为键查询负责人/创建者
            return new HashMap<>();
        }
        Map<Long, User> users = new HashMap<>();
        List<User> loaded = userMapper.selectBatchIds(userIds);
        if (loaded != null) {
            for (User user : loaded) {
                users.put(user.getId(), user);
            }
        }
        return users;
    }

    private BoardTaskVO toVO(BoardTask task, Map<Long, User> users,
                             Map<Long, Long> commentCounts, Map<Long, Long> subtaskCounts) {
        return BoardTaskVO.builder()
                .id(task.getId())
                .projectId(task.getProjectId())
                .parentTaskId(task.getParentTaskId())
                .title(task.getTitle())
                .description(task.getDescription())
                .status(task.getStatus())
                .category(task.getCategory())
                .priority(task.getPriority())
                .assignee(toUserVO(users.get(task.getAssigneeId())))
                .createdBy(toUserVO(users.get(task.getCreatedByUserId())))
                .dueDate(task.getDueDate())
                .position(task.getPosition())
                .aiAssisted(task.getAiAssisted())
                .relatedReportId(task.getRelatedReportId())
                .relatedPersonaId(task.getRelatedPersonaId())
                .relatedCompetitorId(task.getRelatedCompetitorId())
                .completedAt(task.getCompletedAt())
                .createdAt(task.getCreatedAt())
                .updatedAt(task.getUpdatedAt())
                .commentCount(commentCounts.getOrDefault(task.getId(), 0L))
                .subtaskCount(subtaskCounts.getOrDefault(task.getId(), 0L))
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
