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
@TableName("report_export_tasks")
public class ReportExportTask {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private Long reportId;

    /** pdf/ppt/excel */
    private String format;

    /** 请求时报告快照 JSON */
    private String reportSnapshot;

    /** 导出选项 JSON */
    private String options;

    /** pending/running/completed/failed */
    private String status;

    /** 0-100 */
    private Integer progress;

    /** 下载文件名 */
    private String fileName;

    /** 服务端路径 */
    private String filePath;

    /** 文件字节数 */
    private Long fileSize;

    /** 下载 token */
    private String downloadToken;

    /** 失败原因 */
    private String errorMessage;

    private LocalDateTime createdAt;

    private LocalDateTime completedAt;

    private LocalDateTime expiresAt;
}
