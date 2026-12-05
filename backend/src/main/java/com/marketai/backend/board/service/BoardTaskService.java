package com.marketai.backend.board.service;

import com.marketai.backend.board.vo.BoardTaskVO;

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
}
