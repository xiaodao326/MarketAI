package com.marketai.backend.ai.datasource.ws;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 同步进度事件 — 通过 WebSocket 推送给前端
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SyncProgressEvent {

    /** 事件阶段: start / progress / source-done / done / error */
    private String phase;
    private String sourceCode;
    private Long projectId;
    private String keyword;
    /** 0-100 */
    private Integer progress;
    private Integer recordsCount;
    private String message;
    @Builder.Default
    private LocalDateTime timestamp = LocalDateTime.now();
}
