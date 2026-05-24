package com.marketai.backend.ai.datasource;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.registry.DataSourceConfig;
import com.marketai.backend.ai.datasource.registry.DataSourceRegistry;
import com.marketai.backend.ai.datasource.ws.SyncProgressEvent;
import com.marketai.backend.ai.datasource.ws.SyncProgressHandler;
import com.marketai.backend.entity.DataSource;
import com.marketai.backend.entity.Project;
import com.marketai.backend.mapper.DataSourceMapper;
import com.marketai.backend.mapper.ProjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;

/**
 * 数据采集服务
 *
 * 关键能力:
 *   - collectForProject: 项目级全源采集 (定时调度/手动触发)
 *   - collectFromSource: 单源 + 关键词列表 (按需触发, 失败重试 + 限流 + WebSocket 进度)
 *
 * 并发与容错:
 *   - Semaphore 限制同时跑的数据源数 (默认 5)
 *   - 单源失败重试 retryTimes 次 (默认 2), 全失败写日志, 不阻断其他源
 *   - 进度通过 SyncProgressHandler 推送 WebSocket
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CollectorService {

    private final ProjectMapper projectMapper;
    private final DataSourceMapper dataSourceMapper;
    private final DataSourceRegistry registry;
    private final DataSourceConfig dsConfig;
    private final CollectorQueue collectorQueue;
    private final SyncLogger syncLogger;
    private final SyncProgressHandler progressHandler;

    private Semaphore concurrencyLimiter;

    @PostConstruct
    void initLimiter() {
        int max = dsConfig.getCollect().getMaxConcurrentSources();
        this.concurrencyLimiter = new Semaphore(max);
        log.info("[采集] 初始化并发限流: max-concurrent-sources={}", max);
    }

    // ===== 项目级 =====================================================

    public void collectForProject(Long projectId) {
        collectForProject(projectId, "manual");
    }

    public void collectForProject(Long projectId, String syncType) {
        Project project = projectMapper.selectById(projectId);
        if (project == null) {
            log.warn("[采集] 项目不存在: projectId={}", projectId);
            return;
        }
        List<String> keywords = project.getKeywords();
        if (keywords == null || keywords.isEmpty()) {
            log.info("[采集] 项目无关键词: projectId={}", projectId);
            return;
        }

        LocalDate endDate = LocalDate.now();
        LocalDate startDate = endDate.minusDays(6);
        LocalDateTime t0 = LocalDateTime.now();
        log.info("[采集] 项目开始: projectId={}, keywords={}", projectId, keywords);

        progressHandler.broadcast(SyncProgressEvent.builder()
                .phase("start").projectId(projectId).progress(0)
                .message("项目 " + projectId + " 开始采集").build());

        // 遍历所有 enabled 的数据源, 跨源并发
        List<DataSource> enabledSources = registry.getAllMeta().stream()
                .filter(d -> Boolean.TRUE.equals(d.getEnabled()))
                .toList();

        int totalSources = enabledSources.size();
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (int i = 0; i < enabledSources.size(); i++) {
            DataSource ds = enabledSources.get(i);
            final int idx = i;
            futures.add(CompletableFuture.runAsync(() -> {
                collectFromSourceInternal(ds, projectId, keywords, startDate, endDate, syncType);
                int progress = (int) ((idx + 1.0) / totalSources * 100);
                progressHandler.broadcast(SyncProgressEvent.builder()
                        .phase("source-done").sourceCode(ds.getCode()).projectId(projectId)
                        .progress(progress).build());
            }));
        }
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();

        progressHandler.broadcast(SyncProgressEvent.builder()
                .phase("done").projectId(projectId).progress(100)
                .message("耗时 " + Duration.between(t0, LocalDateTime.now()).toMillis() + "ms").build());
        log.info("[采集] 项目完成: projectId={}, 耗时 {}ms",
                projectId, Duration.between(t0, LocalDateTime.now()).toMillis());
    }

    public void collectAll() {
        List<Project> active = projectMapper.selectList(
                new LambdaQueryWrapper<Project>().eq(Project::getStatus, 1));
        log.info("[采集] 全量采集: {} 个活跃项目", active.size());
        for (Project p : active) {
            try {
                collectForProject(p.getId(), "scheduled");
            } catch (Exception e) {
                log.error("[采集] 项目异常: projectId={}, err={}", p.getId(), e.getMessage(), e);
            }
        }
    }

    // ===== 单源采集 ===================================================

    /**
     * 单数据源采集指定关键词列表 (最近 7 天)
     * 失败重试 retryTimes 次, 写日志, 不抛异常
     */
    public int collectFromSource(String sourceCode, Long projectId, List<String> keywords, String syncType) {
        DataSource ds = registry.getMeta(sourceCode).orElse(null);
        if (ds == null) {
            log.warn("[采集] 未注册数据源: code={}", sourceCode);
            return 0;
        }
        LocalDate endDate = LocalDate.now();
        LocalDate startDate = endDate.minusDays(6);
        return collectFromSourceInternal(ds, projectId, keywords, startDate, endDate, syncType);
    }

    /** 内部入口: 拿到 DataSource 元数据后执行, 限流 + 重试 + 日志 + 进度推送 */
    private int collectFromSourceInternal(DataSource ds, Long projectId, List<String> keywords,
                                          LocalDate startDate, LocalDate endDate, String syncType) {
        DataSourceConnector connector = registry.getConnector(ds.getCode()).orElse(null);
        if (connector == null) {
            log.warn("[采集] Connector 缺失: code={}", ds.getCode());
            return 0;
        }
        if (!Boolean.TRUE.equals(ds.getEnabled())) {
            log.debug("[采集] 数据源已禁用, 跳过: code={}", ds.getCode());
            return 0;
        }

        SyncLogger.SyncLogContext ctx = syncLogger.begin(ds.getId(), projectId, syncType);
        int totalRecords = 0;
        int failures = 0;
        StringBuilder errors = new StringBuilder();

        try {
            // 并发限流: 数据源级别许可
            if (!concurrencyLimiter.tryAcquire()) {
                log.info("[采集] 等待并发许可: code={}", ds.getCode());
                concurrencyLimiter.acquire();
            }
            try {
                for (String kw : keywords) {
                    progressHandler.broadcast(SyncProgressEvent.builder()
                            .phase("progress").sourceCode(ds.getCode())
                            .projectId(projectId).keyword(kw).build());
                    int recs = fetchWithRetry(connector, ds, projectId, kw, startDate, endDate, errors);
                    if (recs < 0) failures++; else totalRecords += recs;
                }
            } finally {
                concurrencyLimiter.release();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            syncLogger.finishFailed(ctx, "被中断");
            return 0;
        }

        // 写同步日志 & 更新数据源 last_sync_at
        if (failures == 0) {
            syncLogger.finishSuccess(ctx, totalRecords);
        } else if (failures == keywords.size()) {
            syncLogger.finishFailed(ctx, errors.toString());
        } else {
            syncLogger.finishPartial(ctx, totalRecords, errors.toString());
        }
        ds.setLastSyncAt(LocalDateTime.now());
        dataSourceMapper.updateById(ds);
        registry.updateCache(ds);
        return totalRecords;
    }

    /**
     * 单关键词 fetch, 带 retryTimes 重试
     * 成功返回入队条数, 全部失败返回 -1
     */
    private int fetchWithRetry(DataSourceConnector connector, DataSource ds, Long projectId,
                                String keyword, LocalDate startDate, LocalDate endDate,
                                StringBuilder errors) {
        int retries = dsConfig.getCollect().getRetryTimes();
        Exception last = null;
        for (int attempt = 0; attempt <= retries; attempt++) {
            try {
                List<TrendDataPoint> points = connector.fetch(keyword, startDate, endDate);
                BigDecimal defaultConf = BigDecimal.valueOf(connector.getDefaultConfidence());
                int count = 0;
                for (TrendDataPoint p : points) {
                    p.setProjectId(projectId);
                    p.setSourceId(ds.getId());
                    if (p.getConfidence() == null) p.setConfidence(defaultConf);
                    collectorQueue.enqueue(p);
                    count++;
                }
                log.info("[采集] source={}, keyword={}, 入队 {} 条 (attempt {})",
                        ds.getCode(), keyword, count, attempt + 1);
                return count;
            } catch (Exception e) {
                last = e;
                log.warn("[采集] 失败 attempt {}/{}: source={}, keyword={}, err={}",
                        attempt + 1, retries + 1, ds.getCode(), keyword, e.getMessage());
                if (attempt < retries) {
                    try {
                        Thread.sleep(1000L * (attempt + 1));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        errors.append(keyword).append(":").append(last == null ? "?" : last.getMessage()).append("; ");
        return -1;
    }

    /** 仅测试连通性 (健康检查的轻量版), 不写库 */
    public boolean testConnectivity(String sourceCode) {
        return registry.getConnector(sourceCode)
                .map(DataSourceConnector::healthCheck)
                .orElse(false);
    }
}
