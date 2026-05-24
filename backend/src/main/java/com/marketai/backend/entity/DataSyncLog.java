package com.marketai.backend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("data_sync_logs")
public class DataSyncLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long sourceId;
    private Long projectId;
    private String syncType;     // scheduled / manual / triggered
    private String status;       // success / failed / partial
    private Integer recordsCount;
    private String errorMessage;
    private Integer durationMs;
    private LocalDateTime startedAt;
    private LocalDateTime completedAt;
}
