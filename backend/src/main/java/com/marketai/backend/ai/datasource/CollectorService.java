package com.marketai.backend.ai.datasource;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.marketai.backend.ai.datasource.crypto.ConfigSecurityHelper;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.registry.DataSourceConfig;
import com.marketai.backend.ai.datasource.registry.DataSourceRegistry;
import com.marketai.backend.ai.datasource.ws.SyncProgressEvent;
import com.marketai.backend.ai.datasource.ws.SyncProgressHandler;
import com.marketai.backend.dto.datasource.CrawlPreviewVO;
import com.marketai.backend.entity.DataSource;
import com.marketai.backend.entity.DataSourceUserConfig;
import com.marketai.backend.entity.Project;
import com.marketai.backend.mapper.DataSourceMapper;
import com.marketai.backend.mapper.DataSourceUserConfigMapper;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 数据采集服务
 *
 * 关键能力:
 *   - collectForProject: 项目级全源采集 (定时调度/手动触发)
 *   - collectFromSource: 单源 + 关键词列表 (按需触发, 合并解密后的平台+用户配置)
 *   - previewCrawl: 单源单关键词实时试抓 (不写库, 用于前端调试/验证爬虫)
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
    private final DataSourceUserConfigMapper userConfigMapper;
    private final DataSourceRegistry registry;
    private final DataSourceConfig dsConfig;
    private final ConfigSecurityHelper security;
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
                .message("项目「" + project.getName() + "」开始多源采集").build());

        // 遍历所有 enabled 且非手动上传的数据源, 跨源并发
        List<DataSource> enabledSources = registry.getAllMeta().stream()
                .filter(d -> Boolean.TRUE.equals(d.getEnabled()))
                .filter(d -> !"custom_upload".equals(d.getCode()))
                .toList();

        int totalSources = enabledSources.size();
        if (totalSources == 0) {
            progressHandler.broadcast(SyncProgressEvent.builder()
                    .phase("done").projectId(projectId).progress(100)
                    .recordsCount(0).message("无已启用的自动采集数据源").build());
            return;
        }

        AtomicInteger completedSources = new AtomicInteger(0);
        AtomicInteger totalRecords = new AtomicInteger(0);
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (DataSource ds : enabledSources) {
            futures.add(CompletableFuture.runAsync(() -> {
                int recs = collectFromSourceInternal(
                        ds, project.getUserId(), projectId, keywords, startDate, endDate, syncType, false);
                totalRecords.addAndGet(recs);
                int doneCount = completedSources.incrementAndGet();
                int progress = (int) ((doneCount * 100.0) / totalSources);
                progressHandler.broadcast(SyncProgressEvent.builder()
                        .phase("source-done").sourceCode(ds.getCode()).projectId(projectId)
                        .recordsCount(recs).progress(progress)
                        .message(ds.getName() + " 完成 (" + recs + " 条)").build());
            }));
        }
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();

        long elapsed = Duration.between(t0, LocalDateTime.now()).toMillis();
        progressHandler.broadcast(SyncProgressEvent.builder()
                .phase("done").projectId(projectId).progress(100)
                .recordsCount(totalRecords.get())
                .message("采集完成, 共入队 " + totalRecords.get() + " 条, 耗时 " + elapsed + "ms").build());
        log.info("[采集] 项目完成: projectId={}, records={}, 耗时 {}ms", projectId, totalRecords.get(), elapsed);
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

    public int collectFromSource(String sourceCode, Long projectId, List<String> keywords, String syncType) {
        return collectFromSource(sourceCode, null, projectId, keywords, syncType);
    }

    /**
     * 单数据源采集指定关键词列表 (最近 7 天), 支持合并用户级配置
     * 失败重试 retryTimes 次, 写日志, 不抛异常
     */
    public int collectFromSource(String sourceCode, Long userId, Long projectId,
                                 List<String> keywords, String syncType) {
        DataSource ds = registry.getMeta(sourceCode).orElse(null);
        if (ds == null) {
            log.warn("[采集] 未注册数据源: code={}", sourceCode);
            return 0;
        }
        LocalDate endDate = LocalDate.now();
        LocalDate startDate = endDate.minusDays(6);
        return collectFromSourceInternal(ds, userId, projectId, keywords, startDate, endDate, syncType, true);
    }

    /** 内部入口: 拿到 DataSource 元数据后执行, 限流 + 重试 + 日志 + 进度推送 */
    private int collectFromSourceInternal(DataSource ds, Long userId, Long projectId, List<String> keywords,
                                          LocalDate startDate, LocalDate endDate, String syncType,
                                          boolean emitLifecycleEvents) {
        DataSourceConnector connector = registry.getConnector(ds.getCode()).orElse(null);
        if (connector == null) {
            log.warn("[采集] Connector 缺失: code={}", ds.getCode());
            return 0;
        }
        if (!Boolean.TRUE.equals(ds.getEnabled()) && !emitLifecycleEvents) {
            log.debug("[采集] 数据源已禁用, 跳过: code={}", ds.getCode());
            return 0;
        }

        Map<String, Object> runtimeConfig = resolveDecryptedConfig(ds, userId);
        SyncLogger.SyncLogContext ctx = syncLogger.begin(ds.getId(), projectId, syncType);
        int totalRecords = 0;
        int failures = 0;
        StringBuilder errors = new StringBuilder();

        if (emitLifecycleEvents) {
            progressHandler.broadcast(SyncProgressEvent.builder()
                    .phase("start").sourceCode(ds.getCode()).projectId(projectId).progress(0)
                    .message("开始同步 " + ds.getName()).build());
        }

        try {
            // 并发限流: 数据源级别许可
            if (!concurrencyLimiter.tryAcquire()) {
                log.info("[采集] 等待并发许可: code={}", ds.getCode());
                concurrencyLimiter.acquire();
            }
            try {
                for (int i = 0; i < keywords.size(); i++) {
                    String kw = keywords.get(i);
                    int kwProgress = emitLifecycleEvents ? (int) ((i * 100.0) / Math.max(1, keywords.size())) : 0;
                    progressHandler.broadcast(SyncProgressEvent.builder()
                            .phase("progress").sourceCode(ds.getCode())
                            .projectId(projectId).keyword(kw)
                            .progress(kwProgress)
                            .message("正在抓取 " + ds.getName() + " · " + kw).build());
                    int recs = fetchWithRetry(connector, ds, projectId, kw, startDate, endDate, runtimeConfig, errors);
                    if (recs < 0) failures++; else totalRecords += recs;
                }
            } finally {
                concurrencyLimiter.release();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            syncLogger.finishFailed(ctx, "被中断");
            if (emitLifecycleEvents) {
                progressHandler.broadcast(SyncProgressEvent.builder()
                        .phase("error").sourceCode(ds.getCode()).projectId(projectId)
                        .message("采集被中断").build());
            }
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

        if (emitLifecycleEvents) {
            String phase = (failures == keywords.size() && keywords.size() > 0) ? "error" : "done";
            String msg = "error".equals(phase)
                    ? ds.getName() + " 采集失败: " + errors
                    : ds.getName() + " 同步完成, 写入 " + totalRecords + " 条";
            progressHandler.broadcast(SyncProgressEvent.builder()
                    .phase(phase).sourceCode(ds.getCode()).projectId(projectId)
                    .progress(100).recordsCount(totalRecords).message(msg).build());
        }
        return totalRecords;
    }

    /**
     * 单关键词 fetch, 带 retryTimes 重试
     * 成功返回入队条数, 全部失败返回 -1
     */
    private int fetchWithRetry(DataSourceConnector connector, DataSource ds, Long projectId,
                                String keyword, LocalDate startDate, LocalDate endDate,
                                Map<String, Object> runtimeConfig, StringBuilder errors) {
        int retries = dsConfig.getCollect().getRetryTimes();
        Exception last = null;
        for (int attempt = 0; attempt <= retries; attempt++) {
            try {
                List<TrendDataPoint> points = connector.fetch(keyword, startDate, endDate, runtimeConfig);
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

    // ===== 连通性检查与实时试抓 =========================================

    public boolean testConnectivity(String sourceCode) {
        return testConnectivity(sourceCode, null);
    }

    /** 使用合并解密后的配置测试连通性 */
    public boolean testConnectivity(String sourceCode, Long userId) {
        DataSource ds = registry.getMeta(sourceCode).orElse(null);
        DataSourceConnector connector = registry.getConnector(sourceCode).orElse(null);
        if (connector == null) return false;
        Map<String, Object> runtimeConfig = ds == null ? Map.of() : resolveDecryptedConfig(ds, userId);
        return connector.healthCheck(runtimeConfig);
    }

    /** 单源单关键词实时试抓 (不入库, 直接返回抓取结果和原始证据) */
    public CrawlPreviewVO previewCrawl(String sourceCode, Long userId, String keyword, int days) {
        DataSource ds = registry.getMeta(sourceCode).orElse(null);
        DataSourceConnector connector = registry.getConnector(sourceCode).orElse(null);
        if (ds == null || connector == null) {
            return CrawlPreviewVO.builder()
                    .sourceCode(sourceCode).keyword(keyword).success(false)
                    .points(List.of()).errorMessage("数据源不存在: " + sourceCode).build();
        }
        int clampedDays = Math.max(1, Math.min(30, days));
        LocalDate endDate = LocalDate.now();
        LocalDate startDate = endDate.minusDays(clampedDays - 1L);
        Map<String, Object> runtimeConfig = resolveDecryptedConfig(ds, userId);

        long t0 = System.currentTimeMillis();
        try {
            List<TrendDataPoint> points = connector.fetch(keyword, startDate, endDate, runtimeConfig);
            long elapsed = System.currentTimeMillis() - t0;
            return CrawlPreviewVO.builder()
                    .sourceCode(sourceCode)
                    .sourceName(ds.getName())
                    .keyword(keyword)
                    .crawlMode(connector.getCrawlMode())
                    .success(true)
                    .durationMs(elapsed)
                    .count(points.size())
                    .points(points)
                    .build();
        } catch (Exception e) {
            long elapsed = System.currentTimeMillis() - t0;
            log.warn("[试抓] 失败: source={}, keyword={}, err={}", sourceCode, keyword, e.getMessage());
            return CrawlPreviewVO.builder()
                    .sourceCode(sourceCode)
                    .sourceName(ds.getName())
                    .keyword(keyword)
                    .crawlMode(connector.getCrawlMode())
                    .success(false)
                    .durationMs(elapsed)
                    .count(0)
                    .points(List.of())
                    .errorMessage(e.getMessage())
                    .build();
        }
    }

    /** 合并平台默认配置与用户覆盖配置, 并解密所有敏感字段供 Connector 实际调用 */
    public Map<String, Object> resolveDecryptedConfig(DataSource ds, Long userId) {
        Map<String, Object> merged = new LinkedHashMap<>();
        if (ds.getConfig() != null) {
            merged.putAll(security.decryptSensitive(ds.getConfig()));
        }
        if (userId != null && ds.getId() != null) {
            DataSourceUserConfig override = userConfigMapper.selectOne(
                    new LambdaQueryWrapper<DataSourceUserConfig>()
                            .eq(DataSourceUserConfig::getUserId, userId)
                            .eq(DataSourceUserConfig::getSourceId, ds.getId()));
            if (override != null && override.getCustomConfig() != null) {
                Map<String, Object> userDecrypted = security.decryptSensitive(override.getCustomConfig());
                for (Map.Entry<String, Object> e : userDecrypted.entrySet()) {
                    if (e.getValue() != null && !String.valueOf(e.getValue()).isBlank()) {
                        merged.put(e.getKey(), e.getValue());
                    }
                }
            }
        }
        return merged;
    }
}
