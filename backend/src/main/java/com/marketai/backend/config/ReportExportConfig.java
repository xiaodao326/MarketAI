package com.marketai.backend.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 报告导出线程池配置。
 *
 * <p>导出属于 IO 与 CPU 混合任务，使用虚拟线程按任务创建，避免大报告阻塞请求线程。</p>
 */
@Configuration
public class ReportExportConfig {

    @Bean(name = "reportExportExecutor", destroyMethod = "close")
    public ExecutorService reportExportExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }
}
