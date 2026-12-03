package com.marketai.backend.dto.report;

import lombok.Data;

/**
 * 报告展示设置。
 */
@Data
public class ReportSettings {

    private Boolean showDataSources;

    private Boolean showCharts;

    private Boolean showLogo;
}
