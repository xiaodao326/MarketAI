package com.marketai.backend.board.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 任务评论数聚合结果。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BoardCommentCountVO {

    private Long taskId;

    private long cnt;
}
