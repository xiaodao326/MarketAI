package com.marketai.backend.service.export;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.config.ReportExportProperties;
import com.marketai.backend.config.ShareLinkProperties;
import com.marketai.backend.dto.export.ExportReportRequest;
import com.marketai.backend.dto.export.ReportExportOptions;
import com.marketai.backend.dto.export.ReportSnapshot;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.dto.report.ReportSettings;
import com.marketai.backend.entity.Report;
import com.marketai.backend.entity.ReportExportTask;
import com.marketai.backend.mapper.ReportExportTaskMapper;
import com.marketai.backend.security.TeamAccessService;
import com.marketai.backend.security.TeamContextHolder;
import com.marketai.backend.service.report.ReportBlockValidator;
import com.marketai.backend.vo.export.ExportTaskVO;
import com.marketai.backend.vo.export.ReportRenderVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.context.ApplicationEventPublisher;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ReportExportService 单元测试：任务创建、执行、失败、归属与下载 token 语义。
 *
 * <p>通过 Mock Mapper 与导出器、直接调用 {@link ReportExportService#runTask(Long)}
 * 覆盖异步任务的同步执行路径，不启动 Spring 上下文。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ReportExportService 单元测试")
class ReportExportServiceTest {

    private static final Long OWNER_ID = 1L;
    private static final Long TEAM_ID = 10L;
    private static final Long REPORT_ID = 10L;
    private static final Long TASK_ID = 5L;
    private static final String DOWNLOAD_TOKEN = "download-token";
    private static final String SHARE_TOKEN = "share-token-43-chars";
    private static final String SHARE_BASE_URL = "https://app.marketai.test";

    @Mock
    private ReportExportTaskMapper taskMapper;

    @Mock
    private TeamAccessService teamAccessService;

    @Mock
    private ReportRenderService renderService;

    @Mock
    private ReportExporter pdfExporter;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private ExecutorService executor;

    @TempDir
    private Path storageDir;

    private ObjectMapper objectMapper;
    private ReportBlockValidator blockValidator;
    private ReportExportTaskService taskService;
    private ReportExportProperties properties;
    private ShareLinkProperties shareLinkProperties;
    private ReportExportService service;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        blockValidator = new ReportBlockValidator(objectMapper);
        taskService = new ReportExportTaskService(taskMapper);

        properties = new ReportExportProperties();
        properties.setStorageDir(storageDir.toString());
        shareLinkProperties = new ShareLinkProperties();
        shareLinkProperties.setBaseUrl(SHARE_BASE_URL);

        when(pdfExporter.format()).thenReturn("pdf");
        when(pdfExporter.extension()).thenReturn("pdf");

        service = new ReportExportService(
                blockValidator,
                taskService,
                renderService,
                List.of(pdfExporter),
                objectMapper,
                properties,
                shareLinkProperties,
                eventPublisher,
                executor,
                teamAccessService);
        TeamContextHolder.set(new TeamContextHolder.TeamContext(OWNER_ID, TEAM_ID, Role.VIEWER));
    }

    @AfterEach
    void tearDown() {
        TeamContextHolder.clear();
    }

    @Test
    @DisplayName("创建任务时保存报告快照并生成下载 token")
    void shouldCreateTaskWithSnapshotAndToken() {
        Report report = report();
        when(teamAccessService.requireReport(REPORT_ID, Role.VIEWER)).thenReturn(report);
        when(taskMapper.insert(any(ReportExportTask.class))).thenAnswer(invocation -> {
            ReportExportTask task = invocation.getArgument(0);
            task.setId(TASK_ID);
            return 1;
        });

        ExportReportRequest request = new ExportReportRequest();
        request.setFormat("pdf");
        request.setOptions(ReportExportOptions.builder().showCharts(false).build());

        ExportTaskVO vo = service.start(OWNER_ID, REPORT_ID, request);

        assertThat(vo.getTaskId()).isEqualTo(TASK_ID);
        assertThat(vo.getStatus()).isEqualTo("pending");
        assertThat(vo.getProgress()).isZero();
        assertThat(vo.getDownloadUrl()).isNull();

        ArgumentCaptor<ReportExportTask> captor = ArgumentCaptor.forClass(ReportExportTask.class);
        verify(taskMapper).insert(captor.capture());
        ReportExportTask saved = captor.getValue();
        assertThat(saved.getUserId()).isEqualTo(OWNER_ID);
        assertThat(saved.getReportId()).isEqualTo(REPORT_ID);
        assertThat(saved.getFormat()).isEqualTo("pdf");
        assertThat(saved.getStatus()).isEqualTo("pending");
        assertThat(saved.getDownloadToken()).isNotBlank();
        assertThat(saved.getExpiresAt()).isAfter(LocalDateTime.now().plusDays(6));

        ReportSnapshot snapshot = readJson(saved.getReportSnapshot(), ReportSnapshot.class);
        assertThat(snapshot.getTitle()).isEqualTo("市场分析报告");
        assertThat(snapshot.getVersion()).isEqualTo(3);
        assertThat(snapshot.getProjectId()).isEqualTo(2L);
        assertThat(snapshot.getBlocks()).hasSize(1);

        ReportExportOptions options = readJson(saved.getOptions(), ReportExportOptions.class);
        // 请求显式值覆盖报告设置，未传字段回退设置
        assertThat(options.getShowCharts()).isFalse();
        assertThat(options.getShowDataSources()).isTrue();
        assertThat(options.getIncludeRawAppendix()).isFalse();

        verify(teamAccessService).requireReport(REPORT_ID, Role.VIEWER);
        verify(executor).submit(any(Runnable.class));
    }

    @Test
    @DisplayName("viewer 可以导出同团队报告")
    void shouldAllowViewerToExport() {
        // TeamAccessService 已通过 VIEWER 校验, 模拟 viewer 上下文即可导出
        TeamContextHolder.set(new TeamContextHolder.TeamContext(OWNER_ID, TEAM_ID, Role.VIEWER));
        when(teamAccessService.requireReport(REPORT_ID, Role.VIEWER)).thenReturn(report());
        when(taskMapper.insert(any(ReportExportTask.class))).thenAnswer(invocation -> {
            ReportExportTask task = invocation.getArgument(0);
            task.setId(TASK_ID);
            return 1;
        });

        ExportReportRequest request = new ExportReportRequest();
        request.setFormat("pdf");

        ExportTaskVO vo = service.start(OWNER_ID, REPORT_ID, request);

        assertThat(vo.getStatus()).isEqualTo("pending");
        verify(teamAccessService).requireReport(REPORT_ID, Role.VIEWER);
    }

    @Test
    @DisplayName("跨团队导出返回 8002 且不创建任务")
    void shouldRejectCrossTeamExport() {
        when(teamAccessService.requireReport(REPORT_ID, Role.VIEWER))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));

        ExportReportRequest request = new ExportReportRequest();
        request.setFormat("pdf");

        assertThatThrownBy(() -> service.start(OWNER_ID, REPORT_ID, request))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 8002);
        verify(taskMapper, org.mockito.Mockito.never()).insert(any());
        verify(executor, org.mockito.Mockito.never()).submit(any(Runnable.class));
    }

    @Test
    @DisplayName("执行成功后任务完成并暴露下载 URL")
    void shouldCompleteTaskAndExposeDownloadUrl() throws Exception {
        ReportExportTask task = pendingTask();
        when(taskMapper.selectById(TASK_ID)).thenReturn(task);
        ReportRenderVO rendered = ReportRenderVO.builder()
                .id(REPORT_ID)
                .title("市场分析报告")
                .blocks(List.of())
                .version(3)
                .build();
        when(renderService.render(any(ReportSnapshot.class), any(ReportExportOptions.class)))
                .thenReturn(rendered);
        doAnswer(invocation -> {
            Path target = invocation.getArgument(2);
            Files.writeString(target, "PDFDATA");
            ReportExporter.ProgressCallback callback = invocation.getArgument(3);
            callback.update(100);
            return null;
        }).when(pdfExporter).export(any(), any(), any(), any());

        service.runTask(TASK_ID);

        assertThat(task.getStatus()).isEqualTo("completed");
        assertThat(task.getProgress()).isEqualTo(100);
        assertThat(task.getCompletedAt()).isNotNull();
        assertThat(task.getFileName()).startsWith("市场分析报告_").endsWith(".pdf");
        assertThat(task.getFilePath()).isNotNull();
        assertThat(Files.exists(Path.of(task.getFilePath()))).isTrue();
        assertThat(task.getFileSize()).isEqualTo(7);

        ExportTaskVO vo = service.getTask(OWNER_ID, REPORT_ID, TASK_ID);
        assertThat(vo.getStatus()).isEqualTo("completed");
        assertThat(vo.getProgress()).isEqualTo(100);
        assertThat(vo.getDownloadUrl())
                .isEqualTo("/api/v2/reports/exports/" + DOWNLOAD_TOKEN + "/download");
        assertThat(vo.getError()).isNull();
    }

    @Test
    @DisplayName("导出器异常时任务失败且不生成下载 URL")
    void shouldFailTaskOnExporterError() throws Exception {
        ReportExportTask task = pendingTask();
        when(taskMapper.selectById(TASK_ID)).thenReturn(task);
        when(renderService.render(any(ReportSnapshot.class), any(ReportExportOptions.class)))
                .thenReturn(ReportRenderVO.builder().id(REPORT_ID).title("市场分析报告").build());
        doAnswer(invocation -> {
            Path target = invocation.getArgument(2);
            Files.writeString(target, "PARTIAL");
            throw new IllegalStateException("字体文件缺失");
        }).when(pdfExporter).export(any(), any(), any(), any());

        service.runTask(TASK_ID);

        assertThat(task.getStatus()).isEqualTo("failed");
        assertThat(task.getErrorMessage()).contains("字体文件缺失");
        assertThat(task.getFileName()).isNull();
        assertThat(task.getFilePath()).isNull();
        assertThat(Files.exists(storageDir.resolve(TASK_ID + ".pdf"))).isFalse();

        ExportTaskVO vo = service.getTask(OWNER_ID, REPORT_ID, TASK_ID);
        assertThat(vo.getStatus()).isEqualTo("failed");
        assertThat(vo.getError()).contains("字体文件缺失");
        assertThat(vo.getDownloadUrl()).isNull();
    }

    @Test
    @DisplayName("快照包含分享 token 时 Excel 概览输出分享链接")
    void shouldWriteShareUrlIntoExcelOverview() throws Exception {
        ReportExportTask task = pendingTask(SHARE_TOKEN);
        task.setFormat("excel");
        when(taskMapper.selectById(TASK_ID)).thenReturn(task);
        ReportRenderVO rendered = ReportRenderVO.builder()
                .id(REPORT_ID)
                .title("市场分析报告")
                .blocks(List.of())
                .version(3)
                .build();
        when(renderService.render(any(ReportSnapshot.class), any(ReportExportOptions.class)))
                .thenReturn(rendered);

        ExcelExporter excelExporter = new ExcelExporter(objectMapper);
        ReportExportService excelService = new ReportExportService(
                blockValidator,
                taskService,
                renderService,
                List.of(excelExporter),
                objectMapper,
                properties,
                shareLinkProperties,
                eventPublisher,
                executor,
                teamAccessService);

        excelService.runTask(TASK_ID);

        assertThat(task.getStatus()).isEqualTo("completed");
        assertThat(readOverviewValue(task.getFilePath(), "分享链接"))
                .isEqualTo(SHARE_BASE_URL + "/share/" + SHARE_TOKEN);
    }

    @Test
    @DisplayName("其他用户查询任务返回 7011")
    void shouldRejectOtherUsersTask() {
        ReportExportTask task = pendingTask();
        task.setUserId(2L);
        when(taskMapper.selectById(TASK_ID)).thenReturn(task);

        assertThatThrownBy(() -> service.getTask(OWNER_ID, REPORT_ID, TASK_ID))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7011);
    }

    @Test
    @DisplayName("下载链接过期返回 7012")
    void shouldRejectExpiredDownload() {
        ReportExportTask task = completedTask();
        task.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        when(taskMapper.selectOne(any())).thenReturn(task);

        assertThatThrownBy(() -> service.download(DOWNLOAD_TOKEN))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7012);
    }

    @Test
    @DisplayName("同一下载 token 可重复使用")
    void shouldAllowRepeatedDownload() throws Exception {
        ReportExportTask task = completedTask();
        Path file = storageDir.resolve("report.pdf");
        Files.writeString(file, "PDFDATA");
        task.setFilePath(file.toString());
        when(taskMapper.selectOne(any())).thenReturn(task);

        ReportExportTask first = service.download(DOWNLOAD_TOKEN);
        ReportExportTask second = service.download(DOWNLOAD_TOKEN);

        assertThat(first).isNotNull();
        assertThat(second).isNotNull();
        assertThat(first.getId()).isEqualTo(second.getId());
        verify(taskMapper, org.mockito.Mockito.times(2)).selectOne(any());
    }

    private Report report() {
        ReportSettings settings = new ReportSettings();
        settings.setShowDataSources(true);
        settings.setShowCharts(true);
        settings.setShowLogo(true);
        ReportBlock block = ReportBlock.builder()
                .id("block_1")
                .type("rich_text")
                .order(0)
                .config(Map.of())
                .build();
        return Report.builder()
                .id(REPORT_ID)
                .userId(OWNER_ID)
                .projectId(2L)
                .title("市场分析报告")
                .description("描述")
                .coverConfig(blockValidator.writeCoverConfig(null))
                .settings(blockValidator.writeSettings(settings))
                .blocks(blockValidator.writeBlocks(List.of(block)))
                .version(3)
                .status("draft")
                .build();
    }

    private ReportExportTask pendingTask() {
        return pendingTask(null);
    }

    private ReportExportTask pendingTask(String shareToken) {
        ReportSnapshot snapshot = ReportSnapshot.builder()
                .reportId(REPORT_ID)
                .projectId(2L)
                .title("市场分析报告")
                .description("描述")
                .settings(new ReportSettings())
                .blocks(List.of())
                .version(3)
                .shareToken(shareToken)
                .build();
        return ReportExportTask.builder()
                .id(TASK_ID)
                .userId(OWNER_ID)
                .reportId(REPORT_ID)
                .format("pdf")
                .reportSnapshot(writeJson(snapshot))
                .options(writeJson(ReportExportOptions.fromSettings(snapshot.getSettings())))
                .status("pending")
                .progress(0)
                .downloadToken(DOWNLOAD_TOKEN)
                .expiresAt(LocalDateTime.now().plusDays(7))
                .createdAt(LocalDateTime.now())
                .build();
    }

    private ReportExportTask completedTask() {
        ReportExportTask task = pendingTask();
        task.setStatus("completed");
        task.setProgress(100);
        task.setFileName("市场分析报告_20261204.pdf");
        task.setFileSize(7L);
        task.setCompletedAt(LocalDateTime.now());
        return task;
    }

    /** 读取“报告概览”sheet 中指定标签右侧的文本值。 */
    private String readOverviewValue(String filePath, String label) throws Exception {
        try (InputStream in = Files.newInputStream(Path.of(filePath));
             XSSFWorkbook workbook = new XSSFWorkbook(in)) {
            Sheet sheet = workbook.getSheet("报告概览");
            for (int i = 0; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row != null && row.getCell(0) != null
                        && label.equals(row.getCell(0).getStringCellValue())) {
                    return row.getCell(1) == null ? null : row.getCell(1).getStringCellValue();
                }
            }
            return null;
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T readJson(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
