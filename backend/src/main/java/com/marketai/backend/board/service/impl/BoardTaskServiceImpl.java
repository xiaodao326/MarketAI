package com.marketai.backend.board.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.marketai.backend.board.dto.CreateBoardTaskRequest;
import com.marketai.backend.board.dto.MoveBoardTaskRequest;
import com.marketai.backend.board.dto.UpdateBoardTaskRequest;
import com.marketai.backend.board.entity.BoardComment;
import com.marketai.backend.board.entity.BoardTask;
import com.marketai.backend.board.event.BoardActivityEvent;
import com.marketai.backend.board.event.BoardActivityPublisher;
import com.marketai.backend.board.mapper.BoardCommentMapper;
import com.marketai.backend.board.mapper.BoardTaskMapper;
import com.marketai.backend.board.service.BoardTaskService;
import com.marketai.backend.board.support.BoardTaskValues;
import com.marketai.backend.board.vo.BoardCommentCountVO;
import com.marketai.backend.board.vo.BoardTaskVO;
import com.marketai.backend.board.vo.BoardUserVO;
import com.marketai.backend.board.vo.MoveTaskResultVO;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.Competitor;
import com.marketai.backend.entity.Persona;
import com.marketai.backend.entity.Project;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.TeamMember;
import com.marketai.backend.entity.User;
import com.marketai.backend.mapper.CompetitorMapper;
import com.marketai.backend.mapper.PersonaMapper;
import com.marketai.backend.mapper.ProjectMapper;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.TeamMemberMapper;
import com.marketai.backend.mapper.UserMapper;
import com.marketai.backend.security.TeamAccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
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
 * 看板任务服务实现。
 * <p>列表一次性查询项目全部任务，在内存中统计子任务数、批量查询评论数与用户信息，
 * 避免逐任务查询造成 N+1。创建/更新写操作通过 {@link BoardActivityPublisher} 发布活动事件。</p>
 */
@Service
@RequiredArgsConstructor
public class BoardTaskServiceImpl implements BoardTaskService {

    /** 看板固定列顺序 */
    private static final List<String> STATUSES = List.of("todo", "in_progress", "review", "done");

    /** 新建任务时与同列最大 position 的间距 */
    private static final int POSITION_STEP = 1000;

    private final BoardTaskMapper taskMapper;
    private final BoardCommentMapper commentMapper;
    private final UserMapper userMapper;
    private final ReportMapper reportMapper;
    private final PersonaMapper personaMapper;
    private final CompetitorMapper competitorMapper;
    private final ProjectMapper projectMapper;
    private final TeamMemberMapper teamMemberMapper;
    private final TeamAccessService teamAccessService;
    private final BoardActivityPublisher activityPublisher;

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

    @Override
    public BoardTaskVO create(Long userId, CreateBoardTaskRequest request) {
        // 项目必须属于当前团队且角色至少 editor，团队归属以项目为准
        Project project = teamAccessService.requireProject(request.getProjectId(), Role.EDITOR);

        String status = BoardTaskValues.defaultIfBlank(request.getStatus(), BoardTaskValues.STATUS_TODO);
        String category = BoardTaskValues.defaultIfBlank(request.getCategory(), BoardTaskValues.DEFAULT_CATEGORY);
        String priority = BoardTaskValues.defaultIfBlank(request.getPriority(), BoardTaskValues.DEFAULT_PRIORITY);
        BoardTaskValues.validateOrThrow(status, category, priority);

        validateParent(request.getParentTaskId(), project.getId(), null);
        validateAssignee(request.getAssigneeId(), project.getTeamId());
        validateRelated(request.getRelatedReportId(), request.getRelatedPersonaId(),
                request.getRelatedCompetitorId(), project.getId(), project.getTeamId());

        // 写操作响应需要携带时间戳，插入前显式赋值，避免依赖数据库默认值导致 VO 为 null
        LocalDateTime now = LocalDateTime.now();
        BoardTask task = BoardTask.builder()
                .teamId(project.getTeamId())
                .projectId(project.getId())
                .parentTaskId(request.getParentTaskId())
                .title(request.getTitle().trim())
                .description(request.getDescription())
                .status(status)
                .category(category)
                .priority(priority)
                .assigneeId(request.getAssigneeId())
                .createdByUserId(userId)
                .dueDate(request.getDueDate())
                .position(nextPosition(project.getId(), status))
                .aiAssisted(Boolean.TRUE.equals(request.getAiAssisted()))
                .relatedReportId(request.getRelatedReportId())
                .relatedPersonaId(request.getRelatedPersonaId())
                .relatedCompetitorId(request.getRelatedCompetitorId())
                .completedAt(BoardTaskValues.STATUS_DONE.equals(status) ? now : null)
                .createdAt(now)
                .updatedAt(now)
                .build();
        taskMapper.insert(task);

        BoardTaskVO vo = toVO(task);
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("title", task.getTitle());
        metadata.put("status", task.getStatus());
        activityPublisher.publish(BoardActivityEvent.builder()
                .teamId(task.getTeamId())
                .projectId(task.getProjectId())
                .actorUserId(userId)
                .entityId(task.getId())
                .actorType(BoardActivityPublisher.ACTOR_TYPE_USER)
                .action("created")
                .entityType(BoardActivityPublisher.ENTITY_TYPE_TASK)
                .wsType("task_created")
                .metadata(metadata)
                .payload(vo)
                .build());
        return vo;
    }

    @Override
    public BoardTaskVO update(Long userId, Long taskId, UpdateBoardTaskRequest request) {
        BoardTask task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new BusinessException(ResultCode.BOARD_TASK_NOT_FOUND);
        }
        // 任务所属项目决定团队归属与最后一道权限防线
        Project project = teamAccessService.requireProject(task.getProjectId(), Role.EDITOR);

        BoardTaskValues.validateOrThrow(request.getStatus(), request.getCategory(), request.getPriority());
        validateParent(request.getParentTaskId(), task.getProjectId(), task.getId());
        validateAssignee(request.getAssigneeId(), task.getTeamId());
        validateRelated(request.getRelatedReportId(), request.getRelatedPersonaId(),
                request.getRelatedCompetitorId(), task.getProjectId(), task.getTeamId());

        String oldStatus = task.getStatus();
        Long oldAssigneeId = task.getAssigneeId();
        String newStatus = request.getStatus();

        // 全量覆盖；teamId/projectId/createdByUserId/position 不允许通过该接口修改
        task.setTitle(request.getTitle().trim());
        task.setDescription(request.getDescription());
        task.setStatus(newStatus);
        task.setCategory(request.getCategory());
        task.setPriority(request.getPriority());
        task.setAssigneeId(request.getAssigneeId());
        task.setDueDate(request.getDueDate());
        task.setAiAssisted(Boolean.TRUE.equals(request.getAiAssisted()));
        task.setParentTaskId(request.getParentTaskId());
        task.setRelatedReportId(request.getRelatedReportId());
        task.setRelatedPersonaId(request.getRelatedPersonaId());
        task.setRelatedCompetitorId(request.getRelatedCompetitorId());

        boolean enteringDone = BoardTaskValues.STATUS_DONE.equals(newStatus)
                && !BoardTaskValues.STATUS_DONE.equals(oldStatus);
        if (enteringDone) {
            task.setCompletedAt(LocalDateTime.now());
        } else if (!BoardTaskValues.STATUS_DONE.equals(newStatus)) {
            // 离开 done 清空完成时间
            task.setCompletedAt(null);
        }
        // FieldStrategy.ALWAYS 保证 null 字段真正落库；position/审计列使用 NEVER，不会被写回
        int affected = taskMapper.updateById(task);
        if (affected == 0) {
            // 任务在校验后被并发删除，不能再广播一条不存在的任务
            throw new BusinessException(ResultCode.BOARD_TASK_NOT_FOUND);
        }
        // 数据库通过 ON UPDATE 维护真实时间；响应显式回填当前时间，避免返回写前旧值
        task.setUpdatedAt(LocalDateTime.now());

        BoardTaskVO vo = toVO(task);
        String action;
        if (enteringDone) {
            action = "completed";
        } else if (!Objects.equals(oldAssigneeId, request.getAssigneeId())) {
            action = "assigned";
        } else {
            action = "updated";
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("title", task.getTitle());
        metadata.put("status", newStatus);
        if (!Objects.equals(oldStatus, newStatus)) {
            metadata.put("oldStatus", oldStatus);
            metadata.put("newStatus", newStatus);
        }
        metadata.put("assigneeId", task.getAssigneeId());
        activityPublisher.publish(BoardActivityEvent.builder()
                .teamId(task.getTeamId())
                .projectId(task.getProjectId())
                .actorUserId(userId)
                .entityId(task.getId())
                .actorType(BoardActivityPublisher.ACTOR_TYPE_USER)
                .action(action)
                .entityType(BoardActivityPublisher.ENTITY_TYPE_TASK)
                .wsType("task_updated")
                .metadata(metadata)
                .payload(vo)
                .build());
        return vo;
    }

    @Override
    @Transactional
    public MoveTaskResultVO move(Long userId, Long taskId, MoveBoardTaskRequest request) {
        BoardTask task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new BusinessException(ResultCode.BOARD_TASK_NOT_FOUND);
        }
        // 任务所属项目决定团队归属与最后一道权限防线
        teamAccessService.requireProject(task.getProjectId(), Role.EDITOR);

        String newStatus = request.getNewStatus();
        if (newStatus == null || !BoardTaskValues.STATUSES.contains(newStatus)) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
        String oldStatus = task.getStatus();
        Integer oldPosition = task.getPosition();

        // 乐观锁：数据库当前状态/位置必须与前端携带的旧值一致，否则说明已被他人移动。
        // 这里只是快速失败；真正防并发覆盖的是 updateMovedTask 中 WHERE 的原子条件。
        if (!Objects.equals(oldStatus, request.getOldStatus())
                || !Objects.equals(oldPosition, request.getOldPosition())) {
            throw new BusinessException(ResultCode.BOARD_TASK_CONFLICT);
        }

        // 目标列排除移动任务本身，按 position,id 升序
        List<BoardTask> targetColumn = loadColumn(task.getProjectId(), newStatus, taskId);
        int index = Math.max(0, Math.min(request.getNewPosition(), targetColumn.size()));

        int oldIndex;
        if (Objects.equals(oldStatus, newStatus)) {
            // 同列场景无需再查原列：目标列（不含自身）+ 自身排序即可还原原索引
            oldIndex = currentIndexInColumn(targetColumn, task);
            // 同列同位置视为空操作：不写库、不发事件，避免无意义的广播
            if (oldIndex == index) {
                return MoveTaskResultVO.builder()
                        .task(toVO(task))
                        .rebalanced(false)
                        .build();
            }
        } else {
            oldIndex = indexOfTask(loadColumn(task.getProjectId(), oldStatus, null), taskId);
        }

        boolean enteringDone = BoardTaskValues.STATUS_DONE.equals(newStatus)
                && !BoardTaskValues.STATUS_DONE.equals(oldStatus);
        boolean leavingDone = BoardTaskValues.STATUS_DONE.equals(oldStatus)
                && !BoardTaskValues.STATUS_DONE.equals(newStatus);
        task.setStatus(newStatus);
        if (enteringDone) {
            task.setCompletedAt(LocalDateTime.now());
        } else if (leavingDone) {
            // 离开 done 清空完成时间
            task.setCompletedAt(null);
        }

        boolean rebalanced = false;
        boolean needRebalance = false;
        Integer targetPosition = null;
        if (targetColumn.isEmpty()) {
            // 空列首条固定 1000
            targetPosition = POSITION_STEP;
        } else if (index == 0) {
            // 插入首位：与下一个任务保持一个步长，空间不足则重排
            int next = targetColumn.get(0).getPosition();
            if (next > POSITION_STEP) {
                targetPosition = next - POSITION_STEP;
            } else {
                needRebalance = true;
            }
        } else if (index == targetColumn.size()) {
            // 插入列末：最后一个 position + 步长
            targetPosition = targetColumn.get(targetColumn.size() - 1).getPosition() + POSITION_STEP;
        } else {
            // 插入中间：取前后邻任务的中值；整数中值不再增大说明间隙耗尽
            int prev = targetColumn.get(index - 1).getPosition();
            int next = targetColumn.get(index).getPosition();
            int mid = prev + (next - prev) / 2;
            if (mid > prev) {
                targetPosition = mid;
            } else {
                needRebalance = true;
            }
        }

        if (needRebalance) {
            // 重排：移动任务插入目标索引后，整列按 1000 步长重新编号
            rebalanced = true;
            List<BoardTask> fullColumn = new ArrayList<>(targetColumn);
            fullColumn.add(index, task);
            for (int i = 0; i < fullColumn.size(); i++) {
                BoardTask columnTask = fullColumn.get(i);
                int newPosition = (i + 1) * POSITION_STEP;
                columnTask.setPosition(newPosition);
                if (Objects.equals(columnTask.getId(), task.getId())) {
                    // 移动任务在循环结束后统一按 wrapper 更新 status/position/completedAt
                    continue;
                }
                // 兄弟任务只更新 position：避免把读取到的旧字段与原 updated_at 写回，
                // 覆盖他人期间对标题/负责人等的修改
                taskMapper.update(null, new LambdaUpdateWrapper<BoardTask>()
                        .eq(BoardTask::getId, columnTask.getId())
                        .set(BoardTask::getPosition, newPosition));
            }
            updateMovedTask(task, oldStatus, oldPosition);
        } else {
            task.setPosition(targetPosition);
            updateMovedTask(task, oldStatus, oldPosition);
        }
        // 响应回填当前时间；数据库 updated_at 仍由 ON UPDATE 维护
        task.setUpdatedAt(LocalDateTime.now());

        BoardTaskVO vo = toVO(task);
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("title", task.getTitle());
        metadata.put("oldStatus", oldStatus);
        metadata.put("newStatus", newStatus);
        metadata.put("oldIndex", oldIndex);
        metadata.put("newIndex", index);
        metadata.put("oldPosition", request.getOldPosition());
        metadata.put("newPositionValue", task.getPosition());
        activityPublisher.publish(BoardActivityEvent.builder()
                .teamId(task.getTeamId())
                .projectId(task.getProjectId())
                .actorUserId(userId)
                .entityId(task.getId())
                .actorType(BoardActivityPublisher.ACTOR_TYPE_USER)
                .action(enteringDone ? "completed" : "moved")
                .entityType(BoardActivityPublisher.ENTITY_TYPE_TASK)
                .wsType("task_moved")
                .metadata(metadata)
                .payload(vo)
                .build());

        return MoveTaskResultVO.builder()
                .task(vo)
                .rebalanced(rebalanced)
                .build();
    }

    @Override
    @Transactional
    public void delete(Long userId, Long taskId) {
        BoardTask task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new BusinessException(ResultCode.BOARD_TASK_NOT_FOUND);
        }
        // 任务所属项目决定团队归属与最后一道权限防线
        teamAccessService.requireProject(task.getProjectId(), Role.EDITOR);

        // 评论随任务删除；数据库外键级联之外再显式清理，保证不依赖数据库配置
        commentMapper.delete(new LambdaQueryWrapper<BoardComment>()
                .eq(BoardComment::getTaskId, taskId));
        // 子任务保留，仅解绑父任务，避免级联删除用户未要求删除的任务
        taskMapper.update(null, new LambdaUpdateWrapper<BoardTask>()
                .eq(BoardTask::getParentTaskId, taskId)
                .set(BoardTask::getParentTaskId, null));
        taskMapper.deleteById(taskId);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskId", taskId);
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("title", task.getTitle());
        activityPublisher.publish(BoardActivityEvent.builder()
                .teamId(task.getTeamId())
                .projectId(task.getProjectId())
                .actorUserId(userId)
                .entityId(taskId)
                .actorType(BoardActivityPublisher.ACTOR_TYPE_USER)
                .action("deleted")
                .entityType(BoardActivityPublisher.ENTITY_TYPE_TASK)
                .wsType("task_deleted")
                .metadata(metadata)
                .payload(payload)
                .build());
    }

    /**
     * 父任务必须属于同一项目、自身没有父任务，且不能引用自己（仅允许一层父子关系）。
     */
    private void validateParent(Long parentTaskId, Long projectId, Long selfId) {
        if (parentTaskId == null) {
            return;
        }
        if (Objects.equals(parentTaskId, selfId)) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
        BoardTask parent = taskMapper.selectById(parentTaskId);
        if (parent == null
                || !Objects.equals(parent.getProjectId(), projectId)
                || parent.getParentTaskId() != null) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
    }

    /**
     * 负责人必须是该团队的 active 成员。
     */
    private void validateAssignee(Long assigneeId, Long teamId) {
        if (assigneeId == null) {
            return;
        }
        TeamMember member = teamMemberMapper.selectOne(new LambdaQueryWrapper<TeamMember>()
                .eq(TeamMember::getTeamId, teamId)
                .eq(TeamMember::getUserId, assigneeId)
                .eq(TeamMember::getStatus, "active"));
        if (member == null) {
            throw new BusinessException(ResultCode.TEAM_MEMBER_NOT_FOUND);
        }
    }

    /**
     * 关联资源校验：报告校验团队归属；画像/竞品先按所属项目的团队归属判断，
     * 跨团队返回 8002，同团队但不同项目返回 400。
     */
    private void validateRelated(Long reportId, Long personaId, Long competitorId,
                                 Long projectId, Long teamId) {
        if (reportId != null) {
            Report report = reportMapper.selectById(reportId);
            if (report == null) {
                throw new BusinessException(ResultCode.REPORT_NOT_FOUND);
            }
            if (!Objects.equals(report.getTeamId(), teamId)) {
                throw new BusinessException(ResultCode.TEAM_FORBIDDEN);
            }
        }
        if (personaId != null) {
            Persona persona = personaMapper.selectById(personaId);
            if (persona == null) {
                throw new BusinessException(ResultCode.PERSONA_NOT_FOUND);
            }
            validateRelatedProjectTeam(persona.getProjectId(), projectId, teamId);
        }
        if (competitorId != null) {
            Competitor competitor = competitorMapper.selectById(competitorId);
            if (competitor == null) {
                throw new BusinessException(ResultCode.COMPETITOR_NOT_FOUND);
            }
            validateRelatedProjectTeam(competitor.getProjectId(), projectId, teamId);
        }
    }

    /**
     * 关联资源只有 projectId，需要加载其所属项目判断团队：
     * 项目不存在或跨团队 → 8002；同团队但非当前项目 → 400。
     */
    private void validateRelatedProjectTeam(Long relatedProjectId, Long projectId, Long teamId) {
        Project relatedProject = relatedProjectId == null ? null : projectMapper.selectById(relatedProjectId);
        if (relatedProject == null || !Objects.equals(relatedProject.getTeamId(), teamId)) {
            throw new BusinessException(ResultCode.TEAM_FORBIDDEN);
        }
        if (!Objects.equals(relatedProjectId, projectId)) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
    }

    /**
     * 新建任务的 position = 同项目同状态最大 position + 1000；无记录时为 1000。
     */
    private int nextPosition(Long projectId, String status) {
        BoardTask last = taskMapper.selectOne(new LambdaQueryWrapper<BoardTask>()
                .eq(BoardTask::getProjectId, projectId)
                .eq(BoardTask::getStatus, status)
                .orderByDesc(BoardTask::getPosition)
                .last("LIMIT 1"));
        int max = last == null || last.getPosition() == null ? 0 : last.getPosition();
        return max + POSITION_STEP;
    }

    /**
     * 更新移动任务：只写 status/position/completedAt，并把乐观锁条件放进 UPDATE 的 WHERE。
     * <p>不使用 updateById，避免把读取任务时的旧 title/description/assignee 与原 updated_at
     * 写回，静默覆盖他人期间对同一任务的修改。completedAt 显式 set(null) 才能清空。</p>
     * <p>WHERE 同时匹配读取到的 status/position：并发移动时后到者的 UPDATE 影响 0 行，
     * 抛 8015；重排路径下兄弟任务的 position 更新由 {@code @Transactional} 一起回滚。</p>
     */
    private void updateMovedTask(BoardTask task, String oldStatus, Integer oldPosition) {
        int affected = taskMapper.update(null, new LambdaUpdateWrapper<BoardTask>()
                .eq(BoardTask::getId, task.getId())
                .eq(BoardTask::getStatus, oldStatus)
                .eq(BoardTask::getPosition, oldPosition)
                .set(BoardTask::getStatus, task.getStatus())
                .set(BoardTask::getPosition, task.getPosition())
                .set(BoardTask::getCompletedAt, task.getCompletedAt()));
        if (affected == 0) {
            throw new BusinessException(ResultCode.BOARD_TASK_CONFLICT);
        }
    }

    /**
     * 查询某状态下的任务列（可排除指定任务），按 position、id 升序。
     */
    private List<BoardTask> loadColumn(Long projectId, String status, Long excludeTaskId) {
        List<BoardTask> tasks = taskMapper.selectList(new LambdaQueryWrapper<BoardTask>()
                .eq(BoardTask::getProjectId, projectId)
                .eq(BoardTask::getStatus, status)
                .ne(excludeTaskId != null, BoardTask::getId, excludeTaskId)
                .orderByAsc(BoardTask::getPosition)
                .orderByAsc(BoardTask::getId));
        if (tasks == null) {
            return List.of();
        }
        // 兜底排序，保证中值计算在任何数据来源下都稳定
        return tasks.stream()
                .sorted(Comparator.comparing(BoardTask::getPosition, Comparator.nullsLast(Integer::compareTo))
                        .thenComparing(BoardTask::getId, Comparator.nullsLast(Long::compareTo)))
                .toList();
    }

    /**
     * 计算任务在「包含自身」的列中的 0 基索引。
     * <p>columnWithoutSelf 已按 position、id 升序，统计排在任务之前（不含自身）的元素数量即可。</p>
     */
    private int currentIndexInColumn(List<BoardTask> columnWithoutSelf, BoardTask task) {
        int index = 0;
        for (BoardTask other : columnWithoutSelf) {
            boolean before = other.getPosition() < task.getPosition()
                    || (Objects.equals(other.getPosition(), task.getPosition())
                    && other.getId() < task.getId());
            if (!before) {
                break;
            }
            index++;
        }
        return index;
    }

    private int indexOfTask(List<BoardTask> column, Long taskId) {
        for (int i = 0; i < column.size(); i++) {
            if (Objects.equals(column.get(i).getId(), taskId)) {
                return i;
            }
        }
        return -1;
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

    /**
     * 单任务视图：负责人/创建者单独加载，并单独统计评论数与子任务数。
     * <p>create/update/move 的响应会被前端整体替换任务对象，计数必须准确，
     * 否则卡片角标会被清零；列表路径仍使用批量统计避免 N+1。</p>
     */
    private BoardTaskVO toVO(BoardTask task) {
        Map<Long, User> users = loadUsers(List.of(task));
        Map<Long, Long> commentCounts = new HashMap<>();
        Map<Long, Long> subtaskCounts = new HashMap<>();
        if (task.getId() != null) {
            Long commentCount = commentMapper.selectCount(new LambdaQueryWrapper<BoardComment>()
                    .eq(BoardComment::getTaskId, task.getId()));
            Long subtaskCount = taskMapper.selectCount(new LambdaQueryWrapper<BoardTask>()
                    .eq(BoardTask::getParentTaskId, task.getId()));
            // Mapper 正常不会返回 null；单测 Mock 默认值为 null，这里兜底为 0
            commentCounts.put(task.getId(), commentCount == null ? 0L : commentCount);
            subtaskCounts.put(task.getId(), subtaskCount == null ? 0L : subtaskCount);
        }
        return toVO(task, users, commentCounts, subtaskCounts);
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
