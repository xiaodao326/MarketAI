package com.marketai.backend.ai.datasource.event;

import com.marketai.backend.entity.DataSyncLog;

/**
 * 同步日志落库事件。
 *
 * <p>由 {@code SyncLogger.finish} 发布, 用于把采集流程与 WebSocket 推送解耦;
 * 监听方在推送失败时不得影响采集。</p>
 */
public class SyncLogCreatedEvent {

    private final DataSyncLog log;

    public SyncLogCreatedEvent(DataSyncLog log) {
        this.log = log;
    }

    public DataSyncLog getLog() {
        return log;
    }
}
