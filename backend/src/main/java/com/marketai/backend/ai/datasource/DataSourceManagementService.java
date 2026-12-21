package com.marketai.backend.ai.datasource;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.ai.datasource.crypto.ConfigCryptoService;
import com.marketai.backend.ai.datasource.dto.ResolvedSource;
import com.marketai.backend.ai.datasource.dto.TrendDataPoint;
import com.marketai.backend.ai.datasource.registry.DataSourceRegistry;
import com.marketai.backend.ai.datasource.util.ConnectorUrlValidator;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.dto.datasource.UpdateDataSourceConfigRequest;
import com.marketai.backend.dto.datasource.UpdateUserDataSourceRequest;
import com.marketai.backend.entity.DataSourceInfo;
import com.marketai.backend.entity.DataSourceUserConfig;
import com.marketai.backend.entity.DataSyncLog;
import com.marketai.backend.entity.Project;
import com.marketai.backend.entity.Team;
import com.marketai.backend.mapper.DataSourceMapper;
import com.marketai.backend.mapper.DataSourceUserConfigMapper;
import com.marketai.backend.mapper.DataSyncLogMapper;
import com.marketai.backend.mapper.ProjectMapper;
import com.marketai.backend.mapper.TeamMapper;
import com.marketai.backend.mapper.TrendDataMapper;
import com.marketai.backend.security.TeamAccessService;
import com.marketai.backend.vo.datasource.CrawlPreviewVO;
import com.marketai.backend.vo.datasource.DataSourceStatsVO;
import com.marketai.backend.vo.datasource.DataSourceTestResultVO;
import com.marketai.backend.vo.datasource.DataSourceVO;
import com.marketai.backend.vo.datasource.SyncLogVO;
import com.marketai.backend.vo.datasource.UserDataSourceVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 数据源管理服务：全局/用户配置 CRUD、脱敏、有效配置解析、同步日志与统计。
 *
 * <p>接口返回的配置一律脱敏；写接口只对请求中的明文配置调用加密，绝不重复加密已解密的值。
 * 配置 JSON 解析失败时，读接口按空配置处理并记录 WARN，写接口抛 {@code 6003}。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DataSourceManagementService {

    /** 同步间隔合法范围（小时）；0 表示仅手动同步。 */
    private static final int MIN_SYNC_INTERVAL_HOURS = 0;
    private static final int MAX_SYNC_INTERVAL_HOURS = 168;

    private final DataSourceMapper dataSourceMapper;
    private final DataSourceUserConfigMapper userConfigMapper;
    private final DataSyncLogMapper dataSyncLogMapper;
    private final ProjectMapper projectMapper;
    private final TeamMapper teamMapper;
    private final TeamAccessService teamAccessService;
    private final DataSourceRegistry registry;
    private final ConfigCryptoService crypto;
    private final SyncLogger syncLogger;
    private final TrendDataMapper trendDataMapper;
    private final ObjectMapper objectMapper;

    /**
     * 所有数据源及其状态，config 已脱敏。
     */
    public List<DataSourceVO> listAll() {
        List<DataSourceInfo> sources = dataSourceMapper.selectList(null);
        if (sources == null) {
            return List.of();
        }
        return sources.stream()
                .map(source -> toDataSourceVO(source, crypto.maskSensitive(parseConfig(source.getConfig()))))
                .toList();
    }

    /**
     * 当前用户视角的数据源配置与有效启用状态，customConfig 已脱敏。
     */
    public List<UserDataSourceVO> listMy(Long userId) {
        List<DataSourceInfo> sources = dataSourceMapper.selectList(null);
        if (sources == null) {
            return List.of();
        }
        Map<Long, DataSourceUserConfig> configBySource = userConfigMapper.selectList(
                        new LambdaQueryWrapper<DataSourceUserConfig>()
                                .eq(DataSourceUserConfig::getUserId, userId))
                .stream()
                .filter(config -> config.getSourceId() != null)
                .collect(Collectors.toMap(DataSourceUserConfig::getSourceId, config -> config, (first, second) -> first));

        List<UserDataSourceVO> result = new ArrayList<>(sources.size());
        for (DataSourceInfo source : sources) {
            DataSourceUserConfig userConfig = configBySource.get(source.getId());
            if (userConfig == null) {
                // 没有用户配置行时视为用户启用，有效状态跟随全局开关
                result.add(toUserDataSourceVO(source, null, null, false));
            } else {
                Map<String, Object> storedConfig = parseConfig(userConfig.getCustomConfig());
                result.add(toUserDataSourceVO(source, userConfig,
                        crypto.maskSensitive(storedConfig), !storedConfig.isEmpty()));
            }
        }
        return result;
    }

    /**
     * 更新全局配置与同步间隔；请求中的明文敏感字段加密后保存，响应配置脱敏。
     */
    public DataSourceVO updateGlobalConfig(String code, UpdateDataSourceConfigRequest req) {
        DataSourceInfo source = requireSource(code);
        Integer syncIntervalHours = req == null ? null : req.getSyncIntervalHours();
        if (syncIntervalHours != null && (syncIntervalHours < MIN_SYNC_INTERVAL_HOURS
                || syncIntervalHours > MAX_SYNC_INTERVAL_HOURS)) {
            throw new BusinessException(ResultCode.DATASOURCE_CONFIG_INVALID);
        }

        DataSourceInfo update = DataSourceInfo.builder().id(source.getId()).build();
        Map<String, Object> maskedConfig;
        Map<String, Object> requestConfig = req == null ? null : req.getConfig();
        if (requestConfig != null) {
            // 校验所有 URL 配置项符合该数据源的 HTTPS 域名白名单，防止 SSRF
            ConnectorUrlValidator.validateConfigUrls(code, requestConfig);
            // 在已解密配置上合并请求值：未提交的键保持原值，回显的 "****" 不覆盖真实密钥
            Map<String, Object> merged = new LinkedHashMap<>(decrypt(parseConfig(source.getConfig())));
            merged.putAll(dropMaskedEchoes(requestConfig));
            // 合并后的值均为明文，统一加密后保存
            String encryptedJson = serializeConfig(crypto.encryptSensitive(merged));
            update.setConfig(encryptedJson);
            source.setConfig(encryptedJson);
            maskedConfig = crypto.maskSensitive(merged);
        } else {
            maskedConfig = crypto.maskSensitive(parseConfig(source.getConfig()));
        }
        if (syncIntervalHours != null) {
            update.setSyncIntervalHours(syncIntervalHours);
            source.setSyncIntervalHours(syncIntervalHours);
        }

        if (requestConfig != null || syncIntervalHours != null) {
            dataSourceMapper.updateById(update);
        }
        return toDataSourceVO(source, maskedConfig);
    }

    /**
     * 新增或部分更新当前用户的数据源配置；用户行不存在时创建。
     *
     * <p>部分更新语义：{@code customConfig} 为 null 时保留已存配置（新行为空对象），
     * {@code enabled} 为 null 时保留已存值（新行默认启用）；提交的敏感值以 {@code ****}
     * 结尾视为脱敏回显，保留已存真实值。用户只允许覆盖敏感凭据键，防止通过
     * {@code base_url} 等键触发 SSRF。</p>
     */
    public UserDataSourceVO updateMyConfig(Long userId, String code, UpdateUserDataSourceRequest req) {
        DataSourceInfo source = requireSource(code);
        Map<String, Object> submitted = req == null ? null : req.getCustomConfig();
        if (submitted != null) {
            assertOnlySensitiveKeys(submitted);
        }

        DataSourceUserConfig existing = userConfigMapper.selectOne(
                new LambdaQueryWrapper<DataSourceUserConfig>()
                        .eq(DataSourceUserConfig::getUserId, userId)
                        .eq(DataSourceUserConfig::getSourceId, source.getId()));

        boolean enabled;
        if (req != null && req.getEnabled() != null) {
            enabled = req.getEnabled();
        } else if (existing != null && existing.getEnabled() != null) {
            enabled = existing.getEnabled();
        } else {
            enabled = true;
        }

        // 已存配置解密后作为合并基底；回显值不覆盖真实密钥
        Map<String, Object> merged = existing == null
                ? new LinkedHashMap<>()
                : new LinkedHashMap<>(decrypt(parseConfig(existing.getCustomConfig())));
        if (submitted != null) {
            merged.putAll(dropMaskedEchoes(submitted));
        }

        String encryptedJson = serializeConfig(crypto.encryptSensitive(merged));
        DataSourceUserConfig result;
        if (existing == null) {
            result = DataSourceUserConfig.builder()
                    .userId(userId)
                    .sourceId(source.getId())
                    .enabled(enabled)
                    .customConfig(encryptedJson)
                    .build();
            userConfigMapper.insert(result);
        } else {
            result = DataSourceUserConfig.builder()
                    .id(existing.getId())
                    .userId(userId)
                    .sourceId(source.getId())
                    .enabled(enabled)
                    .customConfig(encryptedJson)
                    .build();
            userConfigMapper.updateById(result);
        }

        return toUserDataSourceVO(source, result,
                crypto.maskSensitive(merged), !merged.isEmpty());
    }

    /**
     * 用全局配置测试数据源连通性，返回健康状态与耗时；连接器异常时返回不健康。
     */
    public DataSourceTestResultVO test(String code) {
        Optional<ResolvedSource> resolved = resolve(code, null);
        if (resolved.isEmpty()) {
            throw new BusinessException(ResultCode.DATASOURCE_NOT_FOUND);
        }
        DataSourceConnector connector = resolved.get().getConnector();
        if (connector == null) {
            throw new BusinessException(ResultCode.DATASOURCE_CONNECTOR_MISSING);
        }

        long startNanos = System.nanoTime();
        boolean healthy;
        String message;
        try {
            // 用解析后的有效配置调用健康检查, 配置变更即时生效
            healthy = connector.healthCheck(resolved.get().getConfig());
            message = healthy ? "数据源连接正常" : "数据源健康检查未通过";
        } catch (Exception e) {
            log.warn("数据源 {} 连通性测试异常", code, e);
            healthy = false;
            message = "健康检查异常: " + e.getMessage();
        }
        long latencyMs = (System.nanoTime() - startNanos) / 1_000_000;
        return DataSourceTestResultVO.builder()
                .healthy(healthy)
                .latencyMs(latencyMs)
                .message(message)
                .build();
    }

    /**
     * 用当前用户的有效配置（全局 + 用户凭据）测试数据源连通性。
     *
     * <p>用于前端提交 Cookie/Cipher-Text 后的即时校验；不会读取其他用户的配置。</p>
     */
    public DataSourceTestResultVO testMyConfig(Long userId, String code) {
        Optional<ResolvedSource> resolved = resolve(code, userId);
        if (resolved.isEmpty()) {
            throw new BusinessException(ResultCode.DATASOURCE_NOT_FOUND);
        }
        DataSourceConnector connector = resolved.get().getConnector();
        if (connector == null) {
            throw new BusinessException(ResultCode.DATASOURCE_CONNECTOR_MISSING);
        }
        long startNanos = System.nanoTime();
        boolean healthy;
        String message;
        try {
            healthy = connector.healthCheck(resolved.get().getConfig());
            message = healthy ? "数据源连接正常" : "数据源健康检查未通过";
        } catch (Exception e) {
            log.warn("数据源 {} 用户连通性测试异常", code, e);
            healthy = false;
            message = "健康检查异常: " + e.getMessage();
        }
        long latencyMs = (System.nanoTime() - startNanos) / 1_000_000;
        return DataSourceTestResultVO.builder()
                .healthy(healthy)
                .latencyMs(latencyMs)
                .message(message)
                .build();
    }

    /**
     * 单源单关键词实时试抓（不入库，用于管理端调试爬虫与核验原始采集证据）。
     *
     * <p>使用当前用户的有效配置（全局配置叠加当前用户的敏感凭据覆盖），
     * 并在抓取出错时捕获异常封装为失败响应，便于前端直观排查。</p>
     */
    public CrawlPreviewVO previewCrawl(Long userId, String code, String keyword, int days) {
        if (keyword == null || keyword.isBlank()) {
            throw new BusinessException(ResultCode.PARAM_ERROR.getCode(), "关键词不能为空");
        }
        Optional<ResolvedSource> resolved = resolve(code, userId);
        if (resolved.isEmpty()) {
            throw new BusinessException(ResultCode.DATASOURCE_NOT_FOUND);
        }
        DataSourceConnector connector = resolved.get().getConnector();
        if (connector == null) {
            throw new BusinessException(ResultCode.DATASOURCE_CONNECTOR_MISSING);
        }

        DataSourceInfo source = resolved.get().getSource();
        String trimmedKeyword = keyword.trim();
        int clampedDays = Math.max(1, Math.min(30, days));
        LocalDate endDate = LocalDate.now();
        LocalDate startDate = endDate.minusDays(clampedDays - 1L);

        long startNanos = System.nanoTime();
        try {
            List<TrendDataPoint> points = connector.fetch(trimmedKeyword, startDate, endDate, resolved.get().getConfig());
            List<TrendDataPoint> safePoints = points == null ? List.of() : points;
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
            return CrawlPreviewVO.builder()
                    .sourceCode(code)
                    .sourceName(source.getName())
                    .keyword(trimmedKeyword)
                    .success(true)
                    .durationMs(durationMs)
                    .count(safePoints.size())
                    .points(safePoints)
                    .build();
        } catch (Exception e) {
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
            log.warn("数据源 {} 实时试抓失败: keyword={}, err={}", code, trimmedKeyword, e.getMessage());
            return CrawlPreviewVO.builder()
                    .sourceCode(code)
                    .sourceName(source.getName())
                    .keyword(trimmedKeyword)
                    .success(false)
                    .durationMs(durationMs)
                    .count(0)
                    .points(List.of())
                    .errorMessage(e.getMessage())
                    .build();
        }
    }

    /**
     * 启用 / 禁用数据源；无连接器时禁止启用，禁用始终允许。
     */
    public DataSourceVO toggle(String code, boolean enabled) {
        DataSourceInfo source = requireSource(code);
        if (enabled && !registry.hasConnector(code)) {
            throw new BusinessException(ResultCode.DATASOURCE_CONNECTOR_MISSING);
        }

        String status = enabled ? DataSourceInfo.STATUS_HEALTHY : DataSourceInfo.STATUS_DISABLED;
        DataSourceInfo update = DataSourceInfo.builder()
                .id(source.getId())
                .enabled(enabled)
                .status(status)
                .build();
        dataSourceMapper.updateById(update);
        source.setEnabled(enabled);
        source.setStatus(status);
        return toDataSourceVO(source, crypto.maskSensitive(parseConfig(source.getConfig())));
    }

    /**
     * 解析指定数据源的有效配置。数据源不存在时返回 empty。
     *
     * <p>有效启用 = 全局启用且（无用户配置行或用户启用）；有效配置 = 解密后的全局配置
     * 叠加解密后的用户配置（用户值覆盖同名键），合并过程不修改输入 Map。</p>
     */
    public Optional<ResolvedSource> resolve(String code, Long userId) {
        DataSourceInfo source = dataSourceMapper.selectOne(
                new LambdaQueryWrapper<DataSourceInfo>().eq(DataSourceInfo::getCode, code));
        if (source == null) {
            return Optional.empty();
        }

        DataSourceUserConfig userConfig = null;
        if (userId != null) {
            userConfig = userConfigMapper.selectOne(
                    new LambdaQueryWrapper<DataSourceUserConfig>()
                            .eq(DataSourceUserConfig::getUserId, userId)
                            .eq(DataSourceUserConfig::getSourceId, source.getId()));
        }

        boolean globalEnabled = Boolean.TRUE.equals(source.getEnabled());
        boolean userEnabled = userConfig == null || Boolean.TRUE.equals(userConfig.getEnabled());
        boolean enabled = globalEnabled && userEnabled;

        Map<String, Object> config = new LinkedHashMap<>(decrypt(parseConfig(source.getConfig())));
        if (userConfig != null && userConfig.getCustomConfig() != null
                && !userConfig.getCustomConfig().isBlank()) {
            // 纵深防御：只允许用户覆盖敏感凭据键，历史脏数据中的 base_url 等键会被忽略
            config.putAll(filterSensitiveKeys(decrypt(parseConfig(userConfig.getCustomConfig()))));
        }

        DataSourceConnector connector = registry.getConnector(code).orElse(null);
        return Optional.of(ResolvedSource.builder()
                .source(source)
                .connector(connector)
                .config(config)
                .enabled(enabled)
                .build());
    }

    /**
     * 项目数据源配置归属用户：优先项目所属团队 owner，团队缺失时回退项目创建者。
     */
    private Long resolveConfigUserId(Project project) {
        if (project.getTeamId() == null) {
            return project.getUserId();
        }
        Team team = teamMapper.selectById(project.getTeamId());
        if (team == null || team.getOwnerUserId() == null) {
            return project.getUserId();
        }
        return team.getOwnerUserId();
    }

    /**
     * 按编码获取数据源，不存在时抛 6001。
     */
    public DataSourceInfo requireSource(String code) {
        DataSourceInfo source = dataSourceMapper.selectOne(
                new LambdaQueryWrapper<DataSourceInfo>().eq(DataSourceInfo::getCode, code));
        if (source == null) {
            throw new BusinessException(ResultCode.DATASOURCE_NOT_FOUND);
        }
        return source;
    }

    /**
     * 解析指定项目的有效数据源配置。
     *
     * <p>先按当前团队校验项目与 editor 角色，再使用项目所属团队 owner 的用户配置；
     * 项目创建者可能已被移出团队，不能作为配置归属。</p>
     */
    public Optional<ResolvedSource> resolveForProject(String code, Long projectId) {
        Project project = teamAccessService.requireProject(projectId, Role.EDITOR);
        return resolve(code, resolveConfigUserId(project));
    }

    /**
     * 分页查询同步日志。管理员查看全部；普通用户只查看自己项目的日志。
     * 普通用户传入 projectId 时按当前团队校验项目与 viewer 角色，管理员可按任意项目过滤。
     */
    public Page<SyncLogVO> listLogs(Long userId, boolean admin, int page, int size,
                                    Long sourceId, Long projectId, String status) {
        if (!admin && projectId != null) {
            teamAccessService.requireProject(projectId, Role.VIEWER);
        }

        Collection<Long> allowedProjectIds = null;
        if (!admin) {
            if (projectId != null) {
                // 项目已通过团队校验, 仅允许该项目的日志
                allowedProjectIds = List.of(projectId);
            } else {
                List<Project> projects = projectMapper.selectList(
                        new LambdaQueryWrapper<Project>().eq(Project::getUserId, userId));
                allowedProjectIds = projects == null ? List.of() : projects.stream()
                        .map(Project::getId)
                        .filter(Objects::nonNull)
                        .toList();
            }
            if (allowedProjectIds.isEmpty()) {
                return emptyLogPage(page, size);
            }
        }

        Page<DataSyncLog> dbPage = syncLogger.getRecentLogs(
                page, size, sourceId, projectId, status, allowedProjectIds);
        Map<Long, String> sourceCodes = sourceCodeMap();
        List<SyncLogVO> records = dbPage.getRecords() == null ? List.of() : dbPage.getRecords().stream()
                .map(log -> toSyncLogVO(log, sourceCodes.get(log.getSourceId())))
                .toList();
        Page<SyncLogVO> result = new Page<>(page, size, dbPage.getTotal());
        result.setRecords(records);
        return result;
    }

    /**
     * 统计今日同步、近 N 天成功率与平均可信度、启停/异常源数量及逐源明细。
     */
    public DataSourceStatsVO stats(int days) {
        LocalDate today = LocalDate.now();
        // 近 days 天包含今天：起点为 days-1 天前的 0 点
        LocalDate windowStart = today.minusDays(days - 1);
        List<DataSyncLog> logs = dataSyncLogMapper.selectList(
                new LambdaQueryWrapper<DataSyncLog>()
                        .ge(DataSyncLog::getStartedAt, windowStart.atStartOfDay()));
        if (logs == null) {
            logs = List.of();
        }

        long total = logs.size();
        long success = countByStatus(logs, "success");
        long failed = countByStatus(logs, "failed");
        long records = logs.stream().mapToLong(this::recordsCount).sum();

        LocalDateTime todayStart = today.atStartOfDay();
        List<DataSyncLog> todayLogs = logs.stream()
                .filter(log -> log.getStartedAt() != null && !log.getStartedAt().isBefore(todayStart))
                .toList();
        Map<Long, Long> todayBySource = todayLogs.stream()
                .filter(log -> log.getSourceId() != null)
                .collect(Collectors.groupingBy(DataSyncLog::getSourceId, Collectors.counting()));
        long todayRecords = todayLogs.stream().mapToLong(this::recordsCount).sum();
        Map<Long, Long> todayRecordsBySource = todayLogs.stream()
                .filter(log -> log.getSourceId() != null)
                .collect(Collectors.groupingBy(DataSyncLog::getSourceId,
                        Collectors.summingLong(this::recordsCount)));

        BigDecimal avgConfidence = trendDataMapper.selectAvgConfidence(null, windowStart);
        if (avgConfidence == null) {
            avgConfidence = BigDecimal.ZERO;
        }

        List<DataSourceInfo> sources = dataSourceMapper.selectList(null);
        if (sources == null) {
            sources = List.of();
        }
        List<DataSourceStatsVO.SourceItem> sourceItems = new ArrayList<>(sources.size());
        for (DataSourceInfo source : sources) {
            SyncLogger.SourceStats sourceStats = syncLogger.getSourceStats(source.getId(), days);
            BigDecimal sourceConfidence = sourceStats == null || sourceStats.getAvgConfidence() == null
                    ? BigDecimal.ZERO
                    : sourceStats.getAvgConfidence();
            sourceItems.add(DataSourceStatsVO.SourceItem.builder()
                    .code(source.getCode())
                    .status(source.getStatus())
                    .lastSyncAt(source.getLastSyncAt())
                    .todaySyncs(todayBySource.getOrDefault(source.getId(), 0L))
                    .todayRecords(todayRecordsBySource.getOrDefault(source.getId(), 0L))
                    .avgConfidence(sourceConfidence)
                    .build());
        }

        return DataSourceStatsVO.builder()
                .enabledSourceCount((int) sources.stream()
                        .filter(source -> Boolean.TRUE.equals(source.getEnabled()))
                        .count())
                .errorSourceCount((int) sources.stream()
                        .filter(source -> DataSourceInfo.STATUS_ERROR.equals(source.getStatus()))
                        .count())
                .today(DataSourceStatsVO.Today.builder()
                        .syncs(todayLogs.size())
                        .success(countByStatus(todayLogs, "success"))
                        .failed(countByStatus(todayLogs, "failed"))
                        .records(todayRecords)
                        .build())
                .last7Days(DataSourceStatsVO.Period.builder()
                        .successRate(total == 0 ? 0.0 : (double) success / total)
                        .records(records)
                        .avgConfidence(avgConfidence)
                        .build())
                .sources(sourceItems)
                .build();
    }

    /**
     * 解析配置 JSON；空串或解析失败时返回空 Map（读路径只记 WARN）。
     */
    private Map<String, Object> parseConfig(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(json, new TypeReference<>() {
            });
            return parsed == null ? new LinkedHashMap<>() : parsed;
        } catch (JsonProcessingException e) {
            log.warn("数据源配置 JSON 解析失败，按空配置处理: {}", e.getMessage());
            return new LinkedHashMap<>();
        }
    }

    /**
     * 序列化配置；失败属于非法配置，抛 6003。
     */
    private String serializeConfig(Map<String, Object> config) {
        try {
            return objectMapper.writeValueAsString(config);
        } catch (JsonProcessingException e) {
            log.warn("数据源配置序列化失败", e);
            throw new BusinessException(ResultCode.DATASOURCE_CONFIG_INVALID);
        }
    }

    /**
     * 解密配置中的敏感字段；null 视为空配置，密文损坏抛 6005。
     */
    private Map<String, Object> decrypt(Map<String, Object> config) {
        try {
            Map<String, Object> decrypted = crypto.decryptSensitive(config);
            return decrypted == null ? new LinkedHashMap<>() : decrypted;
        } catch (IllegalArgumentException e) {
            log.warn("数据源配置解密失败: {}", e.getMessage());
            throw new BusinessException(ResultCode.DATASOURCE_CRYPTO_ERROR);
        }
    }

    /**
     * 校验用户提交的配置只包含敏感凭据键；出现其他键抛 6003。
     *
     * <p>用户不可覆盖 {@code base_url} 等连接目标，否则可构造 SSRF。</p>
     */
    private void assertOnlySensitiveKeys(Map<String, Object> config) {
        for (Map.Entry<String, Object> entry : config.entrySet()) {
            if (!ConfigCryptoService.isSensitiveKey(entry.getKey())) {
                log.warn("用户配置包含非敏感键, 拒绝保存: {}", entry.getKey());
                throw new BusinessException(ResultCode.DATASOURCE_CONFIG_INVALID);
            }
        }
    }

    /**
     * 去掉以 {@code ****} 结尾的脱敏回显值，保留提交的其它键。
     */
    private Map<String, Object> dropMaskedEchoes(Map<String, Object> submitted) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : submitted.entrySet()) {
            Object value = entry.getValue();
            if (ConfigCryptoService.isSensitiveKey(entry.getKey())
                    && value instanceof String text && text.endsWith("****")) {
                continue;
            }
            result.put(entry.getKey(), value);
        }
        return result;
    }

    /**
     * 只保留敏感凭据键；被忽略的键记 WARN（纵深防御，兼容历史脏数据）。
     */
    private Map<String, Object> filterSensitiveKeys(Map<String, Object> config) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : config.entrySet()) {
            if (ConfigCryptoService.isSensitiveKey(entry.getKey())) {
                result.put(entry.getKey(), entry.getValue());
            } else {
                log.warn("忽略用户配置中的非敏感键: {}", entry.getKey());
            }
        }
        return result;
    }

    /**
     * 构造全局数据源响应。
     */
    private DataSourceVO toDataSourceVO(DataSourceInfo source, Map<String, Object> maskedConfig) {
        return DataSourceVO.builder()
                .id(source.getId())
                .code(source.getCode())
                .name(source.getName())
                .category(source.getCategory())
                .enabled(source.getEnabled())
                .syncIntervalHours(source.getSyncIntervalHours())
                .status(source.getStatus())
                .lastHealthCheckAt(source.getLastHealthCheckAt())
                .lastSyncAt(source.getLastSyncAt())
                .config(maskedConfig)
                .connectorAvailable(registry.hasConnector(source.getCode()))
                .build();
    }

    /**
     * 构造用户视角的数据源响应。
     */
    private UserDataSourceVO toUserDataSourceVO(DataSourceInfo source, DataSourceUserConfig userConfig,
                                                Map<String, Object> maskedCustomConfig, boolean hasCustomConfig) {
        boolean globalEnabled = Boolean.TRUE.equals(source.getEnabled());
        boolean userEnabled = userConfig == null || Boolean.TRUE.equals(userConfig.getEnabled());
        return UserDataSourceVO.builder()
                .code(source.getCode())
                .name(source.getName())
                .category(source.getCategory())
                .enabled(globalEnabled)
                .userEnabled(userEnabled)
                .hasCustomConfig(hasCustomConfig)
                .customConfig(maskedCustomConfig)
                .effectiveEnabled(globalEnabled && userEnabled)
                .build();
    }

    /**
     * 构造同步日志响应。
     */
    private SyncLogVO toSyncLogVO(DataSyncLog log, String sourceCode) {
        return SyncLogVO.builder()
                .id(log.getId())
                .sourceId(log.getSourceId())
                .sourceCode(sourceCode)
                .projectId(log.getProjectId())
                .syncType(log.getSyncType())
                .status(log.getStatus())
                .recordsCount(log.getRecordsCount())
                .errorMessage(log.getErrorMessage())
                .durationMs(log.getDurationMs())
                .startedAt(log.getStartedAt())
                .completedAt(log.getCompletedAt())
                .build();
    }

    /**
     * 数据源 ID → 编码映射，用于日志响应补充 sourceCode。
     */
    private Map<Long, String> sourceCodeMap() {
        List<DataSourceInfo> sources = dataSourceMapper.selectList(null);
        if (sources == null) {
            return Map.of();
        }
        return sources.stream()
                .filter(source -> source.getId() != null)
                .collect(Collectors.toMap(DataSourceInfo::getId, DataSourceInfo::getCode, (first, second) -> first));
    }

    /**
     * 构造空日志页。
     */
    private Page<SyncLogVO> emptyLogPage(int page, int size) {
        Page<SyncLogVO> empty = new Page<>(page, size);
        empty.setRecords(List.of());
        empty.setTotal(0);
        return empty;
    }

    /**
     * 统计指定状态的日志数量。
     */
    private long countByStatus(List<DataSyncLog> logs, String status) {
        return logs.stream().filter(log -> status.equals(log.getStatus())).count();
    }

    /**
     * 单条日志的记录数；null 视为 0。
     */
    private long recordsCount(DataSyncLog log) {
        return log.getRecordsCount() == null ? 0L : log.getRecordsCount();
    }
}
