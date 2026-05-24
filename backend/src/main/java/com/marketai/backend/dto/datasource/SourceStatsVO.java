package com.marketai.backend.dto.datasource;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * 数据源统计 VO — /api/v2/datasources/stats 返回
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SourceStatsVO {
    /** 今日同步次数 (success + failed + partial) */
    private Long totalSyncToday;
    /** 今日成功次数 */
    private Long successToday;
    /** 今日失败次数 (failed + partial) */
    private Long failedToday;
    /** 今日新写入记录数 */
    private Long recordsToday;
    /** 数据源粒度: code -> {sync_count, success_count, records_count, status} */
    private Map<String, Map<String, Object>> perSource;
    /** 当前 error 状态数据源数 */
    private Integer errorSources;
}
