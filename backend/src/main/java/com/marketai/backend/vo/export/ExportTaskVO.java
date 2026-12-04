package com.marketai.backend.vo.export;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 导出任务状态响应。
 *
 * <p>downloadUrl 仅在任务 completed 时返回；失败任务只返回 error，不暴露下载地址。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExportTaskVO {

    private Long taskId;

    /** pdf/ppt/excel */
    private String format;

    /** pending/running/completed/failed */
    private String status;

    /** 0-100 */
    private Integer progress;

    private String fileName;

    /** 相对下载地址，仅完成时存在 */
    private String downloadUrl;

    private String error;

    private LocalDateTime expiresAt;

    private LocalDateTime createdAt;

    private LocalDateTime completedAt;
}
