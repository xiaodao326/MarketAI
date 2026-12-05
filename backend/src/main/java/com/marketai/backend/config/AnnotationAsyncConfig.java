package com.marketai.backend.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.SimpleAsyncTaskExecutor;

/**
 * 批注异步线程池配置。
 *
 * <p>{@code @EnableAsync} 已由 {@link BoardAsyncConfig} 开启，这里只补充批注专用的虚拟线程执行器。</p>
 */
@Configuration
public class AnnotationAsyncConfig {

    @Bean(name = "annotationAsyncExecutor")
    public AsyncTaskExecutor annotationAsyncExecutor() {
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("annotation-");
        executor.setVirtualThreads(true);
        return executor;
    }
}
