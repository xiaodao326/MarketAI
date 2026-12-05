package com.marketai.backend.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * 看板异步线程池配置。
 *
 * <p>活动流写入属于短小的 IO 任务，使用虚拟线程按任务创建，避免阻塞业务请求线程。</p>
 */
@Configuration
@EnableAsync
public class BoardAsyncConfig {

    @Bean(name = "boardAsyncExecutor")
    public AsyncTaskExecutor boardAsyncExecutor() {
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("board-");
        executor.setVirtualThreads(true);
        return executor;
    }
}
