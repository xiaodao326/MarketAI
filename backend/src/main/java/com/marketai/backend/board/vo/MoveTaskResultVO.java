package com.marketai.backend.board.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 移动任务结果。
 * <p>rebalanced=true 表示目标列因 position 间隙不足被整体重排，前端应静默重拉看板。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MoveTaskResultVO {

    /** 移动后的任务 */
    private BoardTaskVO task;

    /** 是否对目标列执行了重排 */
    private boolean rebalanced;
}
