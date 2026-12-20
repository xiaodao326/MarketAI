package com.marketai.backend.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.marketai.backend.ai.datasource.CollectorQueue;
import com.marketai.backend.ai.datasource.CollectorService;
import com.marketai.backend.ai.datasource.DataSourceConnector;
import com.marketai.backend.ai.datasource.SyncLogger;
import com.marketai.backend.ai.datasource.crawler.CsvTrendParser;
import com.marketai.backend.ai.datasource.crypto.ConfigSecurityHelper;
import com.marketai.backend.ai.datasource.registry.DataSourceRegistry;
import com.marketai.backend.ai.datasource.ws.SyncProgressEvent;
import com.marketai.backend.ai.datasource.ws.SyncProgressHandler;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.dto.datasource.CrawlPreviewVO;
import com.marketai.backend.dto.datasource.CsvImportVO;
import com.marketai.backend.dto.datasource.DataSourceVO;
import com.marketai.backend.dto.datasource.SourceStatsVO;
import com.marketai.backend.dto.datasource.UpdateDataSourceRequest;
import com.marketai.backend.entity.DataSource;
import com.marketai.backend.entity.DataSourceUserConfig;
import com.marketai.backend.entity.DataSyncLog;
import com.marketai.backend.entity.Project;
import com.marketai.backend.mapper.DataSourceMapper;
import com.marketai.backend.mapper.DataSourceUserConfigMapper;
import com.marketai.backend.mapper.ProjectMapper;
import com.marketai.backend.service.DataSourceManagementService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * 数据源管理 Service
 * - 平台级配置: data_sources (管理员维护)
 * - 用户级覆盖: data_source_user_config (普通用户维护自己的 API Key)
 *
 * 安全策略:
 *   - 返回时敏感字段一律脱敏, 不暴露明文给 API 调用方
 *   - 更新配置时若敏感字段包含脱敏占位符 "****" 或空串, 自动保留原加密值避免误覆盖
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DataSourceManagementServiceImpl implements DataSourceManagementService {

    private final DataSourceRegistry registry;
    private final DataSourceMapper dataSourceMapper;
    private final DataSourceUserConfigMapper userConfigMapper;
    private final ProjectMapper projectMapper;
    private final ConfigSecurityHelper security;
    private final CollectorService collectorService;
    private final CollectorQueue collectorQueue;
    private final CsvTrendParser csvTrendParser;
    private final SyncLogger syncLogger;
    private final SyncProgressHandler progressHandler;

    @Override
    public List<DataSourceVO> listAll() {
        return registry.getAllMeta().stream().map(this::toVO).toList();
    }

    @Override
    public List<DataSourceVO> listForUser(Long userId) {
        List<DataSource> all = registry.getAllMeta();
        Map<Long, DataSourceUserConfig> overrides = loadUserOverrides(userId);
        return all.stream().map(ds -> mergeUserVO(ds, overrides.get(ds.getId()))).toList();
    }

    @Override
    @Transactional
    public DataSourceVO updateConfig(Long userId, String code, UpdateDataSourceRequest req) {
        DataSource ds = mustGet(code);
        String scope = req.getScope() == null ? "user" : req.getScope();
        if ("platform".equals(scope)) {
            applyPlatform(ds, req);
        } else {
            applyUserOverride(userId, ds, req);
        }
        registry.refresh();
        return listForUser(userId).stream()
                .filter(v -> v.getCode().equals(code))
                .findFirst().orElseThrow();
    }

    private void applyPlatform(DataSource ds, UpdateDataSourceRequest req) {
        if (req.getEnabled() != null) {
            ds.setEnabled(req.getEnabled());
            ds.setStatus(req.getEnabled() ? "healthy" : "disabled");
        }
        if (req.getSyncIntervalHours() != null) ds.setSyncIntervalHours(req.getSyncIntervalHours());
        if (req.getConfig() != null) {
            // 合并: 已存在字段被覆盖, 脱敏占位值跳过以防损坏原加密密钥
            Map<String, Object> merged = ds.getConfig() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(ds.getConfig());
            for (Map.Entry<String, Object> e : req.getConfig().entrySet()) {
                if (security.isSensitive(e.getKey())) {
                    if (e.getValue() instanceof String s && !s.isBlank() && !s.contains("****")) {
                        merged.put(e.getKey(), security.encryptValue(s));
                    }
                } else {
                    merged.put(e.getKey(), e.getValue());
                }
            }
            ds.setConfig(merged);
        }
        dataSourceMapper.updateById(ds);
        registry.updateCache(ds);
    }

    private void applyUserOverride(Long userId, DataSource ds, UpdateDataSourceRequest req) {
        DataSourceUserConfig conf = userConfigMapper.selectOne(new LambdaQueryWrapper<DataSourceUserConfig>()
                .eq(DataSourceUserConfig::getUserId, userId)
                .eq(DataSourceUserConfig::getSourceId, ds.getId()));
        boolean insert = (conf == null);
        if (insert) {
            conf = DataSourceUserConfig.builder()
                    .userId(userId).sourceId(ds.getId())
                    .enabled(true).customConfig(new HashMap<>())
                    .build();
        }
        if (req.getEnabled() != null) conf.setEnabled(req.getEnabled());
        if (req.getSyncIntervalHours() != null) {
            // 同步间隔仍记录在平台元数据上 (当前表结构中 user_config 无独立间隔列)
            ds.setSyncIntervalHours(req.getSyncIntervalHours());
            dataSourceMapper.updateById(ds);
            registry.updateCache(ds);
        }
        if (req.getConfig() != null) {
            Map<String, Object> cur = conf.getCustomConfig() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(conf.getCustomConfig());
            for (Map.Entry<String, Object> e : req.getConfig().entrySet()) {
                if (security.isSensitive(e.getKey())) {
                    if (e.getValue() instanceof String s && !s.isBlank() && !s.contains("****")) {
                        cur.put(e.getKey(), security.encryptValue(s));
                    }
                } else {
                    cur.put(e.getKey(), e.getValue());
                }
            }
            conf.setCustomConfig(cur);
        }
        if (insert) userConfigMapper.insert(conf);
        else userConfigMapper.updateById(conf);
    }

    @Override
    public boolean testConnectivity(Long userId, String code) {
        DataSource ds = mustGet(code);
        boolean ok = collectorService.testConnectivity(code, userId);
        ds.setLastHealthCheckAt(LocalDateTime.now());
        if (ok) {
            ds.setStatus(Boolean.TRUE.equals(ds.getEnabled()) ? "healthy" : "disabled");
            ds.setConsecutiveFailures(0);
        } else if (Boolean.TRUE.equals(ds.getEnabled())) {
            ds.setStatus("warning");
        }
        dataSourceMapper.updateById(ds);
        registry.updateCache(ds);
        return ok;
    }

    @Override
    public DataSourceVO setEnabled(Long userId, String code, boolean enabled, String scope) {
        UpdateDataSourceRequest req = new UpdateDataSourceRequest();
        req.setEnabled(enabled);
        req.setScope(scope);
        return updateConfig(userId, code, req);
    }

    @Override
    public int triggerSync(Long userId, String code, Long projectId, List<String> keywords) {
        mustGet(code);
        Project project = mustOwnProject(userId, projectId);

        List<String> kws = (keywords == null || keywords.isEmpty()) ? project.getKeywords() : keywords;
        if (kws == null || kws.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR.getCode(), "项目无关键词");
        }
        // 异步执行, 立即返回
        CompletableFuture.runAsync(() ->
                collectorService.collectFromSource(code, userId, projectId, kws, "manual"));
        log.info("[API] 手动触发单源采集: code={}, projectId={}, kw 数={}", code, projectId, kws.size());
        return kws.size();
    }

    @Override
    public CrawlPreviewVO previewCrawl(Long userId, String code, String keyword, int days) {
        mustGet(code);
        if (keyword == null || keyword.isBlank()) {
            throw new BusinessException(ResultCode.PARAM_ERROR.getCode(), "关键词不能为空");
        }
        return collectorService.previewCrawl(code, userId, keyword.trim(), days);
    }

    @Override
    public CsvImportVO importCsv(Long userId, Long projectId, MultipartFile file) {
        DataSource ds = mustGet("custom_upload");
        mustOwnProject(userId, projectId);
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR.getCode(), "请上传非空 CSV 文件");
        }

        SyncLogger.SyncLogContext ctx = syncLogger.begin(ds.getId(), projectId, "manual");
        try {
            CsvTrendParser.ParseResult parsed = csvTrendParser.parse(file.getInputStream(), projectId, ds.getId());
            int imported = collectorQueue.persistImmediately(parsed.points());

            if (imported > 0) {
                if (parsed.skippedCount() > 0) {
                    syncLogger.finishPartial(ctx, imported, "跳过 " + parsed.skippedCount() + " 行异常数据");
                } else {
                    syncLogger.finishSuccess(ctx, imported);
                }
            } else {
                String err = parsed.warnings().isEmpty() ? "未解析到有效数据行" : String.join("; ", parsed.warnings());
                syncLogger.finishFailed(ctx, err);
            }

            ds.setLastSyncAt(LocalDateTime.now());
            dataSourceMapper.updateById(ds);
            registry.updateCache(ds);

            progressHandler.broadcast(SyncProgressEvent.builder()
                    .phase("done").sourceCode("custom_upload").projectId(projectId)
                    .progress(100).recordsCount(imported)
                    .message("CSV 导入完成: 写入 " + imported + " 条, 跳过 " + parsed.skippedCount() + " 条")
                    .build());

            return CsvImportVO.builder()
                    .projectId(projectId)
                    .importedCount(imported)
                    .skippedCount(parsed.skippedCount())
                    .warnings(parsed.warnings())
                    .build();
        } catch (IOException e) {
            syncLogger.finishFailed(ctx, e.getMessage());
            throw new BusinessException(ResultCode.PARAM_ERROR.getCode(), "CSV 文件解析失败: " + e.getMessage());
        }
    }

    @Override
    public String csvTemplate() {
        return csvTrendParser.sampleTemplate();
    }

    @Override
    public List<DataSyncLog> recentLogs(String code, int page, int size) {
        Long sourceId = code == null || code.isBlank() ? null : mustGet(code).getId();
        return syncLogger.getRecentLogs(sourceId, page, size).getRecords();
    }

    @Override
    public SourceStatsVO stats() {
        List<Map<String, Object>> rows = syncLogger.getSourceStats(1);
        Map<Long, Map<String, Object>> bySource = new LinkedHashMap<>();
        long totalSync = 0, success = 0, failed = 0, recordsTotal = 0;
        for (Map<String, Object> r : rows) {
            Long sourceId = toLong(r.get("sourceId"));
            String status = String.valueOf(r.get("status"));
            long cnt = toLong(r.get("cnt"));
            long records = toLong(r.get("records"));
            totalSync += cnt;
            recordsTotal += records;
            if ("success".equals(status)) success += cnt;
            else failed += cnt;
            Map<String, Object> agg = bySource.computeIfAbsent(sourceId, k -> new HashMap<>());
            agg.merge("syncCount", cnt, (a, b) -> ((Number) a).longValue() + ((Number) b).longValue());
            agg.merge("recordsCount", records, (a, b) -> ((Number) a).longValue() + ((Number) b).longValue());
            if ("success".equals(status)) agg.put("successCount", cnt);
        }

        Map<String, Map<String, Object>> perSource = new LinkedHashMap<>();
        int errorSources = 0;
        for (DataSource ds : registry.getAllMeta()) {
            Map<String, Object> base = bySource.getOrDefault(ds.getId(), new HashMap<>());
            base.put("status", ds.getStatus());
            base.put("name", ds.getName());
            base.putIfAbsent("syncCount", 0L);
            base.putIfAbsent("successCount", 0L);
            base.putIfAbsent("recordsCount", 0L);
            perSource.put(ds.getCode(), base);
            if ("error".equals(ds.getStatus())) errorSources++;
        }
        return SourceStatsVO.builder()
                .totalSyncToday(totalSync)
                .successToday(success)
                .failedToday(failed)
                .recordsToday(recordsTotal)
                .perSource(perSource)
                .errorSources(errorSources)
                .build();
    }

    // ===== helpers =====================================================

    private DataSource mustGet(String code) {
        return registry.getMeta(code)
                .orElseThrow(() -> new BusinessException(ResultCode.NOT_FOUND.getCode(), "数据源不存在: " + code));
    }

    private Project mustOwnProject(Long userId, Long projectId) {
        if (projectId == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR.getCode(), "projectId 必填");
        }
        Project project = projectMapper.selectById(projectId);
        if (project == null) throw new BusinessException(ResultCode.PROJECT_NOT_FOUND);
        if (!project.getUserId().equals(userId)) throw new BusinessException(ResultCode.PROJECT_FORBIDDEN);
        return project;
    }

    private Map<Long, DataSourceUserConfig> loadUserOverrides(Long userId) {
        List<DataSourceUserConfig> list = userConfigMapper.selectList(
                new LambdaQueryWrapper<DataSourceUserConfig>().eq(DataSourceUserConfig::getUserId, userId));
        Map<Long, DataSourceUserConfig> out = new HashMap<>();
        for (DataSourceUserConfig c : list) out.put(c.getSourceId(), c);
        return out;
    }

    private DataSourceVO toVO(DataSource ds) {
        DataSourceConnector connector = registry.getConnector(ds.getCode()).orElse(null);
        return DataSourceVO.builder()
                .id(ds.getId())
                .code(ds.getCode())
                .name(ds.getName())
                .category(ds.getCategory())
                .description(connector != null ? connector.getDescription() : "")
                .metricType(connector != null ? connector.getMetricType() : "search_volume")
                .crawlMode(connector != null ? connector.getCrawlMode() : "live")
                .configFields(connector != null ? connector.getConfigFields() : List.of())
                .defaultConfidence(connector != null ? connector.getDefaultConfidence() : 1.0)
                .enabled(ds.getEnabled())
                .syncIntervalHours(ds.getSyncIntervalHours())
                .config(security.maskSensitive(ds.getConfig()))
                .status(ds.getStatus())
                .consecutiveFailures(ds.getConsecutiveFailures())
                .lastHealthCheckAt(ds.getLastHealthCheckAt())
                .lastSyncAt(ds.getLastSyncAt())
                .userOverride(false)
                .build();
    }

    private DataSourceVO mergeUserVO(DataSource ds, DataSourceUserConfig override) {
        DataSourceVO vo = toVO(ds);
        if (override == null) return vo;
        vo.setEnabled(override.getEnabled() != null ? override.getEnabled() : ds.getEnabled());
        Map<String, Object> merged = vo.getConfig() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(vo.getConfig());
        if (override.getCustomConfig() != null) {
            merged.putAll(security.maskSensitive(override.getCustomConfig()));
        }
        vo.setConfig(merged);
        vo.setUserOverride(true);
        return vo;
    }

    private long toLong(Object o) {
        if (o == null) return 0;
        if (o instanceof Number n) return n.longValue();
        try { return Long.parseLong(o.toString()); } catch (Exception e) { return 0; }
    }
}
