package com.marketai.backend.board.service;

import com.marketai.backend.board.dto.CreateCommentRequest;
import com.marketai.backend.board.vo.BoardCommentVO;

import java.util.List;

/**
 * 看板评论服务。
 */
public interface BoardCommentService {

    /**
     * 按创建时间、ID 升序返回任务评论，并补全作者与被提及用户信息。
     */
    List<BoardCommentVO> list(Long taskId);

    /**
     * 创建评论：保存 Markdown 原文、解析 @ 提及，并发布评论/提及活动事件。
     */
    BoardCommentVO create(Long userId, Long taskId, CreateCommentRequest request);
}
