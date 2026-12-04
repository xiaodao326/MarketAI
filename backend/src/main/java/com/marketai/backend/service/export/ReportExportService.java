package com.marketai.backend.service.export;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.config.ReportExportProperties;
import com.marketai.backend.config.ShareLinkProperties;
import com.marketai.backend.dto.export.ExportReportRequest;
import com.marketai.backend.dto.export.ReportExportOptions;
import com.marketai.backend.dto.export.ReportSnapshot;
import com.marketai.backend.dto.report.ReportSettings;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.ReportExportTask;
import com.marketai.backend.event.ReportExportProgressEvent;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.service.report.ReportBlockValidator;
import com.marketai.backend.vo.export.ExportTaskVO;
import com.marketai.backend.vo.export.ReportRenderVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 报告导出服务：任务创建、虚拟线程执行、状态落库与下载 token 校验。
 *
 * <p>创建任务时对报告做一次快照，worker 只读快照，导出期间的编辑不会影响正在生成的文件。
 * 任务进度通过 {@link ReportExportProgressEvent} 推送给 WebSocket，异常不会抛回执行器。</p>
 */
@Slf4j
@Service
public class ReportExportService {

    private static final String STATUS_PENDING = "pending";
    private static final String STATUS_RUNNING = "running";
    private static final String STATUS_COMPLETED = "completed";
    private static final String STATUS_FAILED = "failed";

    private static final String DOWNLOAD_URL_PREFIX = "/api/v2/reports/exports/";
    private static final String DOWNLOAD_URL_SUFFIX = "/download";
    private static final String DEFAULT_FILE_NAME = "报告";
    private static final int MAX_FILE_NAME_LENGTH = 50;
    private static final int MAX_ERROR_LENGTH = 1000;
    private static final int TOKEN_BYTES = 32;

    private final ReportMapper reportMapper;
    private final ReportBlockValidator blockValidator;
    private final ReportExportTaskService taskService;
    private final ReportRenderService renderService;
    private final ObjectMapper objectMapper;
    private final ReportExportProperties properties;
    private final ShareLinkProperties shareLinkProperties;
    private final ApplicationEventPublisher eventPublisher;
    private final ExecutorService executorService;
    private final Map<String, ReportExporter> exporters;
    private final SecureRandom secureRandom = new SecureRandom();

    public ReportExportService(ReportMapper reportMapper,
                               ReportBlockValidator blockValidator,
                               ReportExportTaskService taskService,
                               ReportRenderService renderService,
                               List<ReportExporter> exporters,
                               ObjectMapper objectMapper,
                               ReportExportProperties properties,
                               ShareLinkProperties shareLinkProperties,
                               ApplicationEventPublisher eventPublisher,
                               @Qualifier("reportExportExecutor") ExecutorService executorService) {
        this.reportMapper = reportMapper;
        this.blockValidator = blockValidator;
        this.taskService = taskService;
        this.renderService = renderService;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.shareLinkProperties = shareLinkProperties;
        this.eventPublisher = eventPublisher;
        this.executorService = executorService;
        // 按格式建立导出器索引；格式重复时保留第一个实现
        this.exporters = exporters == null ? Map.of() : exporters.stream()
                .collect(Collectors.toMap(
                        ReportExporter::format,
                        Function.identity(),
                        (first, second) -> first,
                        LinkedHashMap::new));
    }

    /**
     * 创建导出任务并提交虚拟线程执行，立即返回 pending 状态。
     */
    public ExportTaskVO start(Long userId, Long reportId, ExportReportRequest request) {
        Report report = reportMapper.selectById(reportId);
        if (report == null) {
            throw new BusinessException(ResultCode.REPORT_NOT_FOUND);
        }
        if (!Objects.equals(report.getUserId(), userId)) {
            throw new BusinessException(ResultCode.REPORT_FORBIDDEN);
        }

        String format = normalizeFormat(request == null ? null : request.getFormat());
        if (format == null || !exporters.containsKey(format)) {
            throw new BusinessException(ResultCode.EXPORT_FORMAT_INVALID);
        }

        // 请求时快照，worker 不再读取最新报告
        ReportSnapshot snapshot = ReportSnapshot.from(report, blockValidator);
        ReportExportOptions options = mergeOptions(snapshot.getSettings(), request.getOptions());

        LocalDateTime now = LocalDateTime.now();
        ReportExportTask task = ReportExportTask.builder()
                .userId(userId)
                .reportId(reportId)
                .format(format)
                .reportSnapshot(writeJson(snapshot))
                .options(writeJson(options))
                .status(STATUS_PENDING)
                .progress(0)
                .downloadToken(generateDownloadToken())
                .createdAt(now)
                .expiresAt(now.plusDays(Math.max(1, properties.getRetentionDays())))
                .build();
        taskService.create(task);

        Long taskId = task.getId();
        executorService.submit(() -> runTask(taskId));
        return toVO(task);
    }

    /**
     * 执行导出任务：pending → running → completed/failed，进度实时落库。
     * <p>任何异常都在此吞掉并标记 failed，不会抛回线程池。</p>
     */
    public void runTask(Long taskId) {
        ReportExportTask task = taskService.findById(taskId);
        if (task == null) {
            log.warn("导出任务不存在，跳过执行: taskId={}", taskId);
            return;
        }

        Path target = null;
        try {
            task.setStatus(STATUS_RUNNING);
            task.setProgress(10);
            task.setErrorMessage(null);
            taskService.update(task);
            publish(task);

            ReportSnapshot snapshot = readJson(task.getReportSnapshot(), ReportSnapshot.class);
            ReportExportOptions options = readJson(task.getOptions(), ReportExportOptions.class);
            ReportRenderVO rendered = renderService.render(snapshot, options);
            attachShareUrl(rendered, snapshot);
            updateProgress(task, 30);

            ReportExporter exporter = exporters.get(task.getFormat());
            if (exporter == null) {
                throw new BusinessException(ResultCode.EXPORT_FORMAT_INVALID);
            }
            target = resolveTarget(task, exporter);
            Files.createDirectories(target.getParent());
            updateProgress(task, 60);

            final Path exportTarget = target;
            exporter.export(rendered, options, exportTarget, percent -> {
                // 导出器回调映射到 60-90 区间
                int scaled = 60 + Math.max(0, Math.min(100, percent)) * 30 / 100;
                updateProgress(task, scaled);
            });
            updateProgress(task, 90);

            long fileSize = Files.size(target);
            task.setFileName(buildFileName(snapshot == null ? null : snapshot.getTitle(),
                    exporter.extension()));
            task.setFilePath(target.toString());
            task.setFileSize(fileSize);
            task.setStatus(STATUS_COMPLETED);
            task.setProgress(100);
            task.setCompletedAt(LocalDateTime.now());
            task.setErrorMessage(null);
            taskService.update(task);
            publish(task);
        } catch (Exception e) {
            log.error("报告导出失败: taskId={}, error={}", taskId, e.getMessage(), e);
            task.setStatus(STATUS_FAILED);
            task.setProgress(task.getProgress() == null ? 0 : task.getProgress());
            task.setErrorMessage(buildErrorMessage(e));
            task.setFileName(null);
            task.setFilePath(null);
            task.setFileSize(null);
            deleteFileQuietly(target);
            try {
                taskService.update(task);
                publish(task);
            } catch (Exception updateError) {
                log.error("导出失败状态落库异常: taskId={}, error={}", taskId, updateError.getMessage());
            }
        }
    }

    /**
     * 查询任务状态：仅任务所有者可访问，且必须属于路径中的报告。
     */
    public ExportTaskVO getTask(Long userId, Long reportId, Long taskId) {
        ReportExportTask task = taskService.findById(taskId);
        if (task == null
                || !Objects.equals(task.getUserId(), userId)
                || (reportId != null && !Objects.equals(task.getReportId(), reportId))) {
            throw new BusinessException(ResultCode.EXPORT_TASK_NOT_FOUND);
        }
        return toVO(task);
    }

    /**
     * 校验下载 token 并返回任务；token 可重复使用，过期后才拒绝。
     */
    public ReportExportTask download(String token) {
        ReportExportTask task = taskService.findByDownloadToken(token);
        if (task == null || !STATUS_COMPLETED.equals(task.getStatus())) {
            throw new BusinessException(ResultCode.EXPORT_TASK_NOT_FOUND);
        }
        if (task.getExpiresAt() != null && !task.getExpiresAt().isAfter(LocalDateTime.now())) {
            throw new BusinessException(ResultCode.EXPORT_DOWNLOAD_EXPIRED);
        }
        if (!StringUtils.hasText(task.getFilePath())) {
            throw new BusinessException(ResultCode.EXPORT_GENERATION_FAILED);
        }
        Path path = Path.of(task.getFilePath());
        if (!Files.exists(path)) {
            throw new BusinessException(ResultCode.EXPORT_GENERATION_FAILED);
        }
        return task;
    }

    /**
     * 合并请求选项：显式非 null 覆盖报告设置，未传字段回退设置。
     */
    private ReportExportOptions mergeOptions(ReportSettings settings, ReportExportOptions requested) {
        ReportExportOptions merged = ReportExportOptions.fromSettings(settings);
        if (requested == null) {
            return merged;
        }
        if (requested.getShowDataSources() != null) {
            merged.setShowDataSources(requested.getShowDataSources());
        }
        if (requested.getShowCharts() != null) {
            merged.setShowCharts(requested.getShowCharts());
        }
        if (requested.getShowLogo() != null) {
            merged.setShowLogo(requested.getShowLogo());
        }
        if (requested.getIncludeRawAppendix() != null) {
            merged.setIncludeRawAppendix(requested.getIncludeRawAppendix());
        }
        return merged;
    }

    /**
     * 快照携带分享 token 时，在渲染结果上补充完整分享链接，供 Excel 概览等导出器使用。
     */
    private void attachShareUrl(ReportRenderVO rendered, ReportSnapshot snapshot) {
        if (rendered == null || snapshot == null
                || !StringUtils.hasText(snapshot.getShareToken())) {
            return;
        }
        String base = shareLinkProperties.getBaseUrl() == null
                ? "" : shareLinkProperties.getBaseUrl();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        rendered.setShareUrl(base + "/share/" + snapshot.getShareToken());
    }

    private String normalizeFormat(String format) {
        if (!StringUtils.hasText(format)) {
            return null;
        }
        return format.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * 服务端路径固定为 {storageDir}/{taskId}.{ext}，避免标题参与路径拼接。
     */
    private Path resolveTarget(ReportExportTask task, ReportExporter exporter) {
        Path dir = Path.of(properties.getStorageDir()).toAbsolutePath().normalize();
        return dir.resolve(task.getId() + "." + exporter.extension());
    }

    /**
     * 文件名：{清洗后的标题}_{yyyyMMdd}.{ext}。
     */
    private String buildFileName(String title, String extension) {
        String base = title == null ? "" : title
                .replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_")
                .trim();
        if (base.isEmpty()) {
            base = DEFAULT_FILE_NAME;
        }
        if (base.length() > MAX_FILE_NAME_LENGTH) {
            base = base.substring(0, MAX_FILE_NAME_LENGTH);
        }
        return base + "_" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE) + "." + extension;
    }

    /**
     * 32 字节随机 token，Base64 URL 安全编码（无填充），不可猜测。
     */
    private String generateDownloadToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private void updateProgress(ReportExportTask task, int progress) {
        task.setProgress(progress);
        taskService.update(task);
        publish(task);
    }

    private void publish(ReportExportTask task) {
        String status = task.getStatus();
        boolean completed = STATUS_COMPLETED.equals(status);
        boolean failed = STATUS_FAILED.equals(status);
        ReportExportProgressEvent event = new ReportExportProgressEvent(
                task.getId(),
                task.getUserId(),
                status,
                task.getProgress(),
                completed ? task.getFileName() : null,
                completed ? buildDownloadUrl(task.getDownloadToken()) : null,
                failed ? task.getErrorMessage() : null);
        try {
            eventPublisher.publishEvent(event);
        } catch (Exception e) {
            // 推送失败不得影响导出流程
            log.warn("导出进度事件发布失败: taskId={}, error={}", task.getId(), e.getMessage());
        }
    }

    private String buildDownloadUrl(String token) {
        return DOWNLOAD_URL_PREFIX + token + DOWNLOAD_URL_SUFFIX;
    }

    private ExportTaskVO toVO(ReportExportTask task) {
        boolean completed = STATUS_COMPLETED.equals(task.getStatus());
        boolean failed = STATUS_FAILED.equals(task.getStatus());
        return ExportTaskVO.builder()
                .taskId(task.getId())
                .format(task.getFormat())
                .status(task.getStatus())
                .progress(task.getProgress())
                .fileName(completed ? task.getFileName() : null)
                .downloadUrl(completed ? buildDownloadUrl(task.getDownloadToken()) : null)
                .error(failed ? task.getErrorMessage() : null)
                .expiresAt(task.getExpiresAt())
                .createdAt(task.getCreatedAt())
                .completedAt(task.getCompletedAt())
                .build();
    }

    private String buildErrorMessage(Exception e) {
        String message = e.getMessage();
        if (!StringUtils.hasText(message)) {
            message = ResultCode.EXPORT_GENERATION_FAILED.getMessage();
        }
        return message.length() > MAX_ERROR_LENGTH ? message.substring(0, MAX_ERROR_LENGTH) : message;
    }

    private void deleteFileQuietly(Path target) {
        if (target == null) {
            return;
        }
        try {
            Files.deleteIfExists(target);
        } catch (Exception e) {
            log.warn("清理导出临时文件失败: path={}, error={}", target, e.getMessage());
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("导出任务数据序列化失败", e);
        }
    }

    private <T> T readJson(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("导出任务数据解析失败", e);
        }
    }
}
