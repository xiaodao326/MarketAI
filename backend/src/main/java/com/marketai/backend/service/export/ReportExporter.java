package com.marketai.backend.service.export;

import com.marketai.backend.dto.export.ReportExportOptions;
import com.marketai.backend.vo.export.ReportRenderVO;

import java.nio.file.Path;

/**
 * 报告导出器策略接口。新增导出格式只需实现本接口。
 */
public interface ReportExporter {

    /** 导出格式标识，如 pdf / docx / xlsx / pptx / html */
    String format();

    /** 导出文件扩展名，如 pdf */
    String extension();

    /**
     * 执行导出。
     *
     * @param report   已完成数据填充的渲染结果
     * @param options  导出选项
     * @param target   目标文件路径
     * @param progress 进度回调
     */
    void export(ReportRenderVO report, ReportExportOptions options,
                Path target, ProgressCallback progress) throws Exception;

    @FunctionalInterface
    interface ProgressCallback {
        void update(int percent);
    }
}
