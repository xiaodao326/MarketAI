package com.marketai.backend.ai.datasource.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 项目级采集结果。
 * <p>
 * 除了数据点外, 还携带本次采集中被降级的单元数量（robots 禁止、403、单个 app 失败等），
 * 供采集器区分 success / partial / failed；{@code degradedReason} 只用于日志, 不得包含敏感信息。
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
public class ProjectFetchResult {

    /** 采集到的数据点, 可能为空 */
    private List<TrendDataPoint> points;

    /** 被降级的单元数量（robots/403/单 app 失败等） */
    private int degradedUnits;

    /** 降级原因, 用于同步日志; 不包含密钥等敏感信息 */
    private String degradedReason;
}
