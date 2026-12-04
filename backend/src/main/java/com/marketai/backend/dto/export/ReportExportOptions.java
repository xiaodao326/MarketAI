package com.marketai.backend.dto.export;

import com.marketai.backend.dto.report.ReportSettings;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 报告导出选项。
 * 显式传入的非 null 字段会覆盖报告自身的展示设置；includeRawAppendix 默认 false。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReportExportOptions {

    private Boolean showDataSources;

    private Boolean showCharts;

    private Boolean showLogo;

    private Boolean includeRawAppendix;

    /**
     * 由报告展示设置生成导出选项，缺失字段默认 true，原始附录默认 false。
     */
    public static ReportExportOptions fromSettings(ReportSettings settings) {
        ReportExportOptions options = new ReportExportOptions();
        if (settings == null) {
            options.setShowDataSources(true);
            options.setShowCharts(true);
            options.setShowLogo(true);
        } else {
            options.setShowDataSources(settings.getShowDataSources() != null ? settings.getShowDataSources() : true);
            options.setShowCharts(settings.getShowCharts() != null ? settings.getShowCharts() : true);
            options.setShowLogo(settings.getShowLogo() != null ? settings.getShowLogo() : true);
        }
        options.setIncludeRawAppendix(false);
        return options;
    }
}
