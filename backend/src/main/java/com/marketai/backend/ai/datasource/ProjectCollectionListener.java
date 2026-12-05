package com.marketai.backend.ai.datasource;

import com.marketai.backend.event.ProjectCreatedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * 新项目首次采集监听器。
 *
 * <p>项目创建是用户请求线程，采集可能涉及网络请求，因此异步执行；失败只记日志，
 * 不影响项目创建结果。首次采集会为项目所属团队的所有启用数据源各执行一次。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProjectCollectionListener {

    private final CollectorService collectorService;

    @Async("projectCollectionExecutor")
    @EventListener
    public void onProjectCreated(ProjectCreatedEvent event) {
        if (event == null || event.projectId() == null) {
            return;
        }
        try {
            log.info("[采集] 新项目触发首次采集: projectId={}", event.projectId());
            collectorService.collectForProject(event.projectId());
        } catch (Exception e) {
            log.warn("[采集] 新项目首次采集失败: projectId={}, error={}",
                    event.projectId(), e.getMessage());
        }
    }
}
