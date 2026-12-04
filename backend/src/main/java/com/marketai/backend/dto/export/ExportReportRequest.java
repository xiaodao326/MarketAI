package com.marketai.backend.dto.export;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 创建导出任务请求。
 *
 * <p>format 仅支持 pdf/ppt/excel；options 中显式非 null 的字段覆盖报告自身的展示设置。</p>
 */
@Data
public class ExportReportRequest {

    /** 导出格式：pdf/ppt/excel */
    @NotBlank(message = "导出格式不能为空")
    private String format;

    /** 导出选项，可为空（回退报告设置） */
    private ReportExportOptions options;
}
