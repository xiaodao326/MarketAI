package com.marketai.backend.board.service;

import com.marketai.backend.board.dto.CreateBoardTaskRequest;
import com.marketai.backend.board.dto.MoveBoardTaskRequest;
import com.marketai.backend.board.dto.UpdateBoardTaskRequest;
import com.marketai.backend.board.vo.BoardTaskVO;
import com.marketai.backend.board.vo.MoveTaskResultVO;

import java.util.List;
import java.util.Map;

/**
 * 看板任务服务。
 */
public interface BoardTaskService {

    /**
     * 查询项目全部任务并按状态分组。
     * 始终返回 todo/in_progress/review/done 四个键，键内按 position、id 升序。
     */
    Map<String, List<BoardTaskVO>> listGrouped(Long projectId);

    /**
     * 创建任务：校验项目/负责人/父任务/关联资源后落库，并发布 created 活动事件。
     */
    BoardTaskVO create(Long userId, CreateBoardTaskRequest request);

    /**
     * 全量更新任务：null 可空字段会被清空，维护 completed_at 并发布活动事件。
     */
    BoardTaskVO update(Long userId, Long taskId, UpdateBoardTaskRequest request);

    /**
     * 移动任务：乐观锁校验 oldStatus/oldPosition，使用中值策略计算目标 position，
     * 间隙不足时重排目标列；维护 completed_at 并发布活动事件。
     */
    MoveTaskResultVO move(Long userId, Long taskId, MoveBoardTaskRequest request);

    /**
     * 删除任务：同时删除评论，子任务仅解绑父任务，并发布 deleted 活动事件。
     */
    void delete(Long userId, Long taskId);
}
