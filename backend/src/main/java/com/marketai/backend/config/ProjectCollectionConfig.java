package com.marketai.backend.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.SimpleAsyncTaskExecutor;

/**
 * 新项目首次采集线程池。
 *
 * <p>使用虚拟线程隔离网络采集，避免占用请求线程；{@code @EnableAsync} 已由其他配置开启。</p>
 */
@Configuration
public class ProjectCollectionConfig {

    @Bean(name = "projectCollectionExecutor")
    public AsyncTaskExecutor projectCollectionExecutor() {
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("project-collect-");
        executor.setVirtualThreads(true);
        return executor;
    }
}
