package com.marketai.backend.vo.datasource;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 数据源连通性测试结果。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DataSourceTestResultVO {

    private boolean healthy;
    private long latencyMs;
    private String message;
}
