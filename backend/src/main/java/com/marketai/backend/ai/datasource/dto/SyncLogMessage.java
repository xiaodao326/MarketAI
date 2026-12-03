package com.marketai.backend.ai.datasource.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 同步日志 WebSocket 消息, 同步日志落库后推送给管理员连接。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SyncLogMessage {

    /** 同步日志 ID (data_sync_logs.id) */
    private Long id;

    /** 数据源 ID */
    private Long sourceId;

    /** 数据源编码, 如 weibo */
    private String sourceCode;

    /** 数据源显示名称 */
    private String sourceName;

    /** 项目 ID, 全量同步为 null */
    private Long projectId;

    /** 同步类型: scheduled/manual/triggered */
    private String syncType;

    /** 状态: success/failed/partial */
    private String status;

    /** 写入记录条数 */
    private Integer recordsCount;

    /** 失败原因, 成功时为 null */
    private String errorMessage;

    /** 耗时(毫秒) */
    private Integer durationMs;

    private LocalDateTime startedAt;
    private LocalDateTime completedAt;
}
