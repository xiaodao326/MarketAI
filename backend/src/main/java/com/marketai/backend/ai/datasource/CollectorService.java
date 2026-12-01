package com.marketai.backend.ai.datasource;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.marketai.backend.ai.datasource.dto.ResolvedSource;
import com.marketai.backend.ai.datasource.dto.SyncProgressMessage;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.health.HealthChecker;
import com.marketai.backend.ai.datasource.registry.DataSourceConfig;
import com.marketai.backend.ai.datasource.registry.DataSourceRegistry;
import com.marketai.backend.ai.datasource.ws.SyncProgressWebSocketHandler;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.entity.Project;
import com.marketai.backend.mapper.DataSourceMapper;
import com.marketai.backend.mapper.ProjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/**
 * 数据采集主流程服务。
 *
 * <p>按「数据源 + 项目所有者」解析有效配置后采集：每个项目使用其 owner 的启用状态与
 * 合并配置；同一数据源的并发采集受信号量限制；同步过程写入日志、反馈健康状态并通过
 * WebSocket 广播进度。源、项目、关键词级别的失败彼此隔离，单点失败不影响其余采集。</p>
 */
@Slf4j
@Service
public class CollectorService {

    /** 单关键词最多尝试次数（首次 + 2 次重试）。 */
    private static final int MAX_ATTEMPTS = 3;

    /** 采集最近 7 天数据。 */
    private static final int RECENT_DAYS = 7;

    private static final String STATUS_SUCCESS = "success";
    private static final String STATUS_PARTIAL = "partial";
    private static final String STATUS_FAILED = "failed";
    private static final String STATUS_RUNNING = "running";

    /** 连接器未提供可信度时的默认值。 */
    private static final BigDecimal DEFAULT_CONFIDENCE = new BigDecimal("1.00");

    private final DataSourceManagementService managementService;
    private final DataSourceRegistry registry;
    private final DataSourceMapper dataSourceMapper;
    private final ProjectMapper projectMapper;
    private final CollectorQueue collectorQueue;
    private final SyncLogger syncLogger;
    private final HealthChecker healthChecker;
    private final SyncProgressWebSocketHandler progressHandler;

    /** 限制同一时刻的并发采集数量。 */
    private final Semaphore syncSemaphore;

    /** 正在运行的任务标识：源级为 code，项目级为 code + ":" + projectId。 */
    private final Set<String> running = ConcurrentHashMap.newKeySet();

    /** 重试退避基数（毫秒），测试通过反射置 0 关闭等待。 */
    private long retryBackoffMs = 1000L;

    public CollectorService(DataSourceManagementService managementService,
                            DataSourceRegistry registry,
                            DataSourceMapper dataSourceMapper,
                            ProjectMapper projectMapper,
                            CollectorQueue collectorQueue,
                            SyncLogger syncLogger,
                            HealthChecker healthChecker,
                            SyncProgressWebSocketHandler progressHandler,
                            DataSourceConfig dataSourceConfig) {
        this.managementService = managementService;
        this.registry = registry;
        this.dataSourceMapper = dataSourceMapper;
        this.projectMapper = projectMapper;
        this.collectorQueue = collectorQueue;
        this.syncLogger = syncLogger;
        this.healthChecker = healthChecker;
        this.progressHandler = progressHandler;
        this.syncSemaphore = new Semaphore(Math.max(1, dataSourceConfig.getSyncSemaphorePermits()));
    }

    /**
     * 异步触发单个数据源的全量采集；已有同源任务在运行时返回 false。
     */
    public boolean triggerSourceAsync(String code, String syncType) {
        if (!running.add(code)) {
            log.info("[采集] 数据源已在运行, 跳过: code={}", code);
            return false;
        }
        Thread.ofVirtual().name("collector-source-" + code).start(() -> {
            try {
                collectSourceForAllProjects(code, syncType);
            } catch (Exception e) {
                log.error("[采集] 数据源异步采集异常: code={}", code, e);
            } finally {
                running.remove(code);
            }
        });
        return true;
    }

    /**
     * 异步触发指定项目下单个数据源的采集；项目不存在或已在运行时返回 false。
     */
    public boolean triggerProjectSourceAsync(Long projectId, String code, String syncType) {
        Project project = projectMapper.selectById(projectId);
        if (project == null) {
            log.warn("[采集] 项目不存在, 跳过: projectId={}", projectId);
            return false;
        }
        String key = code + ":" + projectId;
        if (!running.add(key)) {
            log.info("[采集] 项目数据源已在运行, 跳过: key={}", key);
            return false;
        }
        Thread.ofVirtual().name("collector-project-" + projectId).start(() -> {
            try {
                collectFromSource(code, projectId, project.getKeywords(), syncType);
            } catch (Exception e) {
                log.error("[采集] 项目异步采集异常: projectId={}, code={}", projectId, code, e);
            } finally {
                running.remove(key);
            }
        });
        return true;
    }

    /**
     * 为指定数据源的所有活跃项目采集数据，逐个项目使用其 owner 的有效配置。
     *
     * <p>数据源不存在时抛出 6001；连接器缺失时写一条失败日志并返回。其余异常都在
     * 项目或关键词级别捕获，不向调用方抛出。</p>
     */
    public void collectSourceForAllProjects(String code, String syncType) {
        // 数据源不存在属于参数错误，允许 6001 向上传播
        DataSourceInfo source = managementService.requireSource(code);
        if (registry.getConnector(code).isEmpty()) {
            String message = "未找到数据源连接器: " + code;
            log.warn("[采集] {}", message);
            // 更新 last_sync_at, 避免 60 秒调度持续把该源判定为到期并重复触发
            updateLastSync(source.getId());
            SyncLogger.SyncContext ctx = syncLogger.start(source.getId(), null, syncType);
            syncLogger.finish(ctx, 0, STATUS_FAILED, message);
            healthChecker.recordFailure(source.getId());
            broadcast("sync_failed", code, null, null, 0, 0, STATUS_FAILED, message);
            return;
        }

        // 先创建同步上下文再获取许可：start 抛异常时不会泄漏许可
        SyncLogger.SyncContext ctx = syncLogger.start(source.getId(), null, syncType);
        int processed = 0;
        int successCount = 0;
        int failureCount = 0;
        int records = 0;
        List<String> errors = new ArrayList<>();
        syncSemaphore.acquireUninterruptibly();
        try {
            updateLastSync(source.getId());
            List<Project> projects = selectActiveProjects();
            int total = countKeywords(projects);
            broadcast("sync_started", code, null, null, 0, total, STATUS_RUNNING, null);

            for (Project project : projects) {
                Long projectId = project.getId();
                try {
                    Optional<ResolvedSource> resolved = managementService.resolve(code, project.getUserId());
                    if (resolved.isEmpty() || !resolved.get().isEnabled()
                            || resolved.get().getConnector() == null) {
                        // 用户禁用该源或连接器不可用, 跳过该项目
                        continue;
                    }
                    ResolvedSource resolvedSource = resolved.get();
                    Long sourceId = resolveSourceId(resolvedSource, source);
                    for (String keyword : keywordsOf(project)) {
                        processed++;
                        try {
                            records += collectKeyword(resolvedSource, sourceId, projectId, keyword);
                            successCount++;
                            broadcastProgress(project.getUserId(), code, projectId, keyword, processed, total, null);
                        } catch (Exception e) {
                            failureCount++;
                            String message = "关键词 " + keyword + " 采集失败: " + e.getMessage();
                            errors.add(message);
                            log.warn("[采集] source={}, projectId={}, keyword={}, error={}",
                                    code, projectId, keyword, e.getMessage());
                            broadcastProgress(project.getUserId(), code, projectId, keyword, processed, total, message);
                        }
                    }
                } catch (Exception e) {
                    // 单项目异常不影响后续项目
                    failureCount++;
                    errors.add("项目 " + projectId + " 采集失败: " + e.getMessage());
                    log.error("[采集] 项目异常: code={}, projectId={}", code, projectId, e);
                }
            }

            String status = resolveStatus(successCount, failureCount);
            String errorMessage = errors.isEmpty() ? null : String.join("; ", errors);
            syncLogger.finish(ctx, records, status, errorMessage);
            if (STATUS_FAILED.equals(status)) {
                healthChecker.recordFailure(source.getId());
            } else {
                healthChecker.recordSuccess(source.getId());
            }
            // 聚合广播只包含通用计数与状态, 不携带关键词/项目ID等租户数据;
            // 同步日志的 errorMessage 仍保留明细供管理员排查
            broadcast(STATUS_FAILED.equals(status) ? "sync_failed" : "sync_completed",
                    code, null, null, processed, total, status,
                    aggregateMessage(status, processed, failureCount));
        } catch (Exception e) {
            // 采集流程自身异常：保证日志与健康反馈落地，再释放许可
            log.error("[采集] 数据源采集流程异常: code={}", code, e);
            String message = "采集流程异常: " + e.getMessage();
            syncLogger.finish(ctx, records, STATUS_FAILED, message);
            healthChecker.recordFailure(source.getId());
            // 聚合广播不携带异常文本, 避免其可能嵌入的关键词/项目信息泄露
            broadcast("sync_failed", code, null, null, processed, 0, STATUS_FAILED, "采集流程异常");
        } finally {
            syncSemaphore.release();
        }
    }

    /**
     * 项目级采集：遍历所有启用的数据源，逐个调用单源采集。保留 v1 手动触发行为。
     */
    public void collectForProject(Long projectId) {
        Project project = projectMapper.selectById(projectId);
        if (project == null) {
            log.warn("[采集] 项目不存在: projectId={}", projectId);
            return;
        }
        List<DataSourceInfo> sources = dataSourceMapper.selectList(
                new LambdaQueryWrapper<DataSourceInfo>().eq(DataSourceInfo::getEnabled, true));
        if (sources == null || sources.isEmpty()) {
            return;
        }
        for (DataSourceInfo source : sources) {
            try {
                collectFromSource(source.getCode(), projectId, project.getKeywords(), "manual");
            } catch (Exception e) {
                // 单数据源异常不影响其他数据源
                log.error("[采集] 数据源异常: source={}, projectId={}", source.getCode(), projectId, e);
            }
        }
    }

    /**
     * 项目级单数据源采集：使用项目 owner 的有效配置，写带 projectId 的同步日志。
     */
    public void collectFromSource(String code, Long projectId, List<String> keywords, String syncType) {
        Project project = projectMapper.selectById(projectId);
        if (project == null) {
            log.warn("[采集] 项目不存在: projectId={}", projectId);
            return;
        }
        Optional<ResolvedSource> resolved = managementService.resolve(code, project.getUserId());
        if (resolved.isEmpty()) {
            log.warn("[采集] 数据源不存在: code={}", code);
            return;
        }
        ResolvedSource resolvedSource = resolved.get();
        if (!resolvedSource.isEnabled() || resolvedSource.getConnector() == null) {
            log.info("[采集] 数据源不可用, 跳过: code={}, projectId={}", code, projectId);
            return;
        }
        Long sourceId = resolvedSource.getSource() == null ? null : resolvedSource.getSource().getId();

        // 先创建同步上下文再获取许可：start 抛异常时不会泄漏许可
        SyncLogger.SyncContext ctx = syncLogger.start(sourceId, projectId, syncType);
        List<String> safeKeywords = keywords == null ? List.of()
                : keywords.stream().filter(keyword -> keyword != null && !keyword.isBlank()).toList();
        int total = safeKeywords.size();
        int processed = 0;
        int successCount = 0;
        int failureCount = 0;
        int records = 0;
        List<String> errors = new ArrayList<>();
        syncSemaphore.acquireUninterruptibly();
        try {
            updateLastSync(sourceId);
            Long ownerId = project.getUserId();
            broadcastToUser(ownerId, "sync_started", code, projectId, null, 0, total, STATUS_RUNNING, null);
            for (String keyword : safeKeywords) {
                processed++;
                try {
                    records += collectKeyword(resolvedSource, sourceId, projectId, keyword);
                    successCount++;
                    broadcastProgress(ownerId, code, projectId, keyword, processed, total, null);
                } catch (Exception e) {
                    failureCount++;
                    String message = "关键词 " + keyword + " 采集失败: " + e.getMessage();
                    errors.add(message);
                    broadcastProgress(ownerId, code, projectId, keyword, processed, total, message);
                }
            }

            String status = resolveStatus(successCount, failureCount);
            String errorMessage = errors.isEmpty() ? null : String.join("; ", errors);
            syncLogger.finish(ctx, records, status, errorMessage);
            // 项目级采集不反馈全局数据源健康状态, 只有源级 collectSourceForAllProjects 才更新
            broadcastToUser(ownerId, STATUS_FAILED.equals(status) ? "sync_failed" : "sync_completed",
                    code, projectId, null, processed, total, status, errorMessage);
        } catch (Exception e) {
            log.error("[采集] 项目数据源采集流程异常: code={}, projectId={}", code, projectId, e);
            syncLogger.finish(ctx, records, STATUS_FAILED, e.getMessage());
            broadcastToUser(project.getUserId(), "sync_failed", code, projectId, null,
                    processed, total, STATUS_FAILED, e.getMessage());
        } finally {
            syncSemaphore.release();
        }
    }

    /**
     * 采集单个关键词并全部入队，返回入队的数据点数量。
     */
    private int collectKeyword(ResolvedSource resolvedSource, Long sourceId, Long projectId, String keyword) {
        LocalDate endDate = LocalDate.now();
        LocalDate startDate = endDate.minusDays(RECENT_DAYS - 1);
        List<TrendDataPoint> points = fetchWithRetry(resolvedSource.getConnector(), keyword,
                startDate, endDate, resolvedSource.getConfig());
        if (points == null || points.isEmpty()) {
            return 0;
        }
        for (TrendDataPoint point : points) {
            point.setProjectId(projectId);
            point.setSourceId(sourceId);
            if (point.getConfidence() == null) {
                point.setConfidence(DEFAULT_CONFIDENCE);
            }
            collectorQueue.enqueue(point);
        }
        return points.size();
    }

    /**
     * 带重试的采集：最多 3 次，前两次失败后分别等待 retryBackoffMs * attempt，最后抛出异常。
     */
    private List<TrendDataPoint> fetchWithRetry(DataSourceConnector connector, String keyword,
                                                LocalDate startDate, LocalDate endDate,
                                                Map<String, Object> config) {
        Map<String, Object> effectiveConfig = config == null ? Map.of() : config;
        Exception last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                return connector.fetch(keyword, startDate, endDate, effectiveConfig);
            } catch (Exception e) {
                last = e;
                log.warn("[采集] 关键词 {} 第 {}/{} 次采集失败: {}",
                        keyword, attempt, MAX_ATTEMPTS, e.getMessage());
                if (attempt < MAX_ATTEMPTS) {
                    backoff(attempt);
                }
            }
        }
        if (last instanceof RuntimeException runtimeException) {
            throw runtimeException;
        }
        throw new RuntimeException("关键词 " + keyword + " 采集失败: " + last.getMessage(), last);
    }

    /**
     * 重试退避等待；retryBackoffMs 为 0 时直接返回。
     */
    private void backoff(int attempt) {
        if (retryBackoffMs <= 0) {
            return;
        }
        try {
            Thread.sleep(retryBackoffMs * attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("采集重试等待被中断", e);
        }
    }

    /**
     * 生成源级聚合广播的通用摘要, 只包含计数与状态, 不含关键词/项目等租户数据。
     */
    private String aggregateMessage(String status, int processed, int failureCount) {
        if (STATUS_SUCCESS.equals(status)) {
            return "采集完成，共 " + processed + " 个关键词";
        }
        if (STATUS_PARTIAL.equals(status)) {
            return "采集完成，共 " + processed + " 个关键词，" + failureCount + " 个失败";
        }
        return failureCount + " 个关键词采集失败";
    }

    /**
     * 汇总状态：无失败为 success；有成功有失败为 partial；全部失败为 failed。
     */
    private String resolveStatus(int successCount, int failureCount) {
        if (failureCount == 0) {
            return STATUS_SUCCESS;
        }
        return successCount > 0 ? STATUS_PARTIAL : STATUS_FAILED;
    }

    /**
     * 更新数据源最后同步时间；失败只记日志，不中断采集。
     */
    private void updateLastSync(Long sourceId) {
        if (sourceId == null) {
            return;
        }
        try {
            dataSourceMapper.updateById(DataSourceInfo.builder()
                    .id(sourceId)
                    .lastSyncAt(LocalDateTime.now())
                    .build());
        } catch (Exception e) {
            log.warn("[采集] 更新 last_sync_at 失败: sourceId={}, error={}", sourceId, e.getMessage());
        }
    }

    /**
     * 查询所有活跃项目（status=1）。
     */
    private List<Project> selectActiveProjects() {
        List<Project> projects = projectMapper.selectList(
                new LambdaQueryWrapper<Project>().eq(Project::getStatus, 1));
        return projects == null ? List.of() : projects;
    }

    /**
     * 统计所有项目的关键词总数，作为进度总数。
     */
    private int countKeywords(List<Project> projects) {
        int total = 0;
        for (Project project : projects) {
            total += keywordsOf(project).size();
        }
        return total;
    }

    /**
     * 过滤空关键词，避免 null/空白关键词进入采集。
     */
    private List<String> keywordsOf(Project project) {
        List<String> keywords = project.getKeywords();
        if (keywords == null) {
            return List.of();
        }
        return keywords.stream()
                .filter(keyword -> keyword != null && !keyword.isBlank())
                .toList();
    }

    /**
     * 优先使用解析结果中的数据源 ID，缺失时回退到源级查询结果。
     */
    private Long resolveSourceId(ResolvedSource resolvedSource, DataSourceInfo fallback) {
        if (resolvedSource.getSource() != null && resolvedSource.getSource().getId() != null) {
            return resolvedSource.getSource().getId();
        }
        return fallback.getId();
    }

    /**
     * 向项目所有者推送关键词级进度, 避免跨租户泄露关键词。
     */
    private void broadcastProgress(Long ownerId, String code, Long projectId, String keyword,
                                   int processed, int total, String message) {
        broadcastToUser(ownerId, "sync_progress", code, projectId, keyword, processed, total,
                STATUS_RUNNING, message);
    }

    /**
     * 广播源级聚合事件（不含 keyword/projectId）；处理器内部已隔离发送异常。
     */
    private void broadcast(String type, String code, Long projectId, String keyword,
                           int processed, int total, String status, String message) {
        progressHandler.broadcast(message(type, code, projectId, keyword, processed, total, status, message));
    }

    /**
     * 只向指定用户推送项目级事件；处理器内部已隔离发送异常。
     */
    private void broadcastToUser(Long userId, String type, String code, Long projectId, String keyword,
                                 int processed, int total, String status, String message) {
        progressHandler.broadcastToUser(userId,
                message(type, code, projectId, keyword, processed, total, status, message));
    }

    /**
     * 构造 WebSocket 进度消息。
     */
    private SyncProgressMessage message(String type, String code, Long projectId, String keyword,
                                        int processed, int total, String status, String detail) {
        return SyncProgressMessage.builder()
                .type(type)
                .sourceCode(code)
                .projectId(projectId)
                .keyword(keyword)
                .processed(processed)
                .total(total)
                .status(status)
                .message(detail)
                .timestamp(LocalDateTime.now())
                .build();
    }
}
