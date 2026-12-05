package com.marketai.backend.event;

/**
 * 项目创建事件。
 *
 * <p>项目创建完成后发布，由 {@code ProjectCollectionListener} 异步触发首次采集，
 * 避免新项目要等到下一个数据源调度周期才有趋势数据。</p>
 */
public record ProjectCreatedEvent(Long projectId) {
}
