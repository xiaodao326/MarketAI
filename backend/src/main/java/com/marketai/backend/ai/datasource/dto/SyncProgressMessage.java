package com.marketai.backend.ai.datasource.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 数据源同步进度消息, 通过 WebSocket 广播给前端。
 *
 * <p>事件类型: sync_started / sync_progress / sync_completed / sync_failed。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SyncProgressMessage {

    /** 事件类型 */
    private String type;

    /** 数据源编码, 如 weibo */
    private String sourceCode;

    private Long projectId;

    /** 项目所属团队 ID, 项目级事件推送给团队 active 成员 */
    private Long teamId;

    private String keyword;

    /** 已处理关键词数 */
    private int processed;

    /** 总关键词数 */
    private int total;

    /** 同步状态: running / success / failed / partial */
    private String status;

    /** 附加说明, 可为空 */
    private String message;

    private LocalDateTime timestamp;
}
