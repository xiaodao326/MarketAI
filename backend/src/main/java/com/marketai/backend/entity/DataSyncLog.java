package com.marketai.backend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 数据同步日志实体 (data_sync_logs)
 * 每次同步结束时写入一条完整记录。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("data_sync_logs")
public class DataSyncLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long sourceId;

    /** 项目级同步时填写, 全量同步为 null */
    private Long projectId;

    /** 同步类型: scheduled/manual/triggered */
    private String syncType;

    /** 状态: success/failed/partial */
    private String status;

    /** 写入记录条数 */
    private Integer recordsCount;

    private String errorMessage;

    /** 耗时(毫秒) */
    private Integer durationMs;

    private LocalDateTime startedAt;
    private LocalDateTime completedAt;
}
