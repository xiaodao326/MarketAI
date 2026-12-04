package com.marketai.backend.event;

/**
 * 导出任务进度事件。
 *
 * <p>由 {@code ReportExportService} 在任务状态/进度变化时发布，
 * {@code ReportExportWebSocketHandler} 监听后只向任务所有者推送。</p>
 */
public class ReportExportProgressEvent {

    private final Long taskId;
    private final Long userId;
    private final String status;
    private final Integer progress;
    private final String fileName;
    private final String downloadUrl;
    private final String error;

    public ReportExportProgressEvent(Long taskId, Long userId, String status, Integer progress,
                                     String fileName, String downloadUrl, String error) {
        this.taskId = taskId;
        this.userId = userId;
        this.status = status;
        this.progress = progress;
        this.fileName = fileName;
        this.downloadUrl = downloadUrl;
        this.error = error;
    }

    public Long getTaskId() {
        return taskId;
    }

    public Long getUserId() {
        return userId;
    }

    public String getStatus() {
        return status;
    }

    public Integer getProgress() {
        return progress;
    }

    public String getFileName() {
        return fileName;
    }

    public String getDownloadUrl() {
        return downloadUrl;
    }

    public String getError() {
        return error;
    }
}
