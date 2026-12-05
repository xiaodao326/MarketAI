package com.marketai.backend.board.service;

import com.marketai.backend.board.event.BoardActivityEvent;
import com.marketai.backend.board.vo.ActivityLogVO;

import java.util.List;

/**
 * 看板活动流服务。
 */
public interface ActivityService {

    /**
     * 将活动事件落库为 activity_logs，并返回带操作者信息的 VO（供后续 WebSocket 推送复用）。
     */
    ActivityLogVO record(BoardActivityEvent event);

    /**
     * 按团队查询活动流，id 游标倒序分页，可按实体类型/ID 筛选。
     */
    List<ActivityLogVO> list(Long teamId, int limit, Long beforeId, String entityType, Long entityId);
}
