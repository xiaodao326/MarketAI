package com.marketai.backend.vo.datasource;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 数据源统计响应：全局源数量、今日同步、近 N 天成功率与逐源明细。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DataSourceStatsVO {

    private int enabledSourceCount;
    private int errorSourceCount;
    private Today today;
    private Period last7Days;
    private List<SourceItem> sources;

    /**
     * 今日同步聚合。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Today {
        private long syncs;
        private long success;
        private long failed;
        /** 今日同步日志 recordsCount 之和。 */
        private long records;
    }

    /**
     * 近 N 天同步聚合。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Period {
        private double successRate;
        private long records;
        private BigDecimal avgConfidence;
    }

    /**
     * 单个数据源的统计明细。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SourceItem {
        private String code;
        private String status;
        private LocalDateTime lastSyncAt;
        private long todaySyncs;
        /** 该数据源今日同步日志 recordsCount 之和。 */
        private long todayRecords;
        private BigDecimal avgConfidence;
    }
}
