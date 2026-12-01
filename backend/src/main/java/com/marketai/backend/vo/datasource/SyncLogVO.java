package com.marketai.backend.vo.datasource;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 同步日志响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SyncLogVO {

    private Long id;
    private Long sourceId;
    private String sourceCode;
    private Long projectId;
    private String syncType;
    private String status;
    private Integer recordsCount;
    private String errorMessage;
    private Integer durationMs;
    private LocalDateTime startedAt;
    private LocalDateTime completedAt;
}
