package com.marketai.backend.controller;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.dto.datasource.CrawlPreviewRequest;
import com.marketai.backend.dto.datasource.CrawlPreviewVO;
import com.marketai.backend.dto.datasource.CsvImportVO;
import com.marketai.backend.dto.datasource.DataSourceVO;
import com.marketai.backend.dto.datasource.SourceStatsVO;
import com.marketai.backend.dto.datasource.TriggerSyncRequest;
import com.marketai.backend.dto.datasource.UpdateDataSourceRequest;
import com.marketai.backend.entity.DataSyncLog;
import com.marketai.backend.entity.User;
import com.marketai.backend.service.DataSourceManagementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 多数据源管理 v2 接口
 * 提供数据源列表、参数配置、连通性测试、实时爬虫试抓、手动同步、CSV 导入、同步日志与统计
 */
@Slf4j
@RestController
@RequestMapping("/api/v2/datasources")
@RequiredArgsConstructor
@Tag(name = "数据源管理 v2", description = "多数据源配置、爬虫试抓、健康监控、同步触发、CSV 导入与日志查询")
public class DataSourceV2Controller {

    private final DataSourceManagementService service;

    @GetMapping
    @Operation(summary = "列出所有数据源 (含平台级状态)")
    public Result<List<DataSourceVO>> listAll(@AuthenticationPrincipal User user) {
        requireUser(user);
        return Result.success(service.listAll());
    }

    @GetMapping("/my")
    @Operation(summary = "当前用户的数据源配置 (合并平台默认 + 用户覆盖)")
    public Result<List<DataSourceVO>> listMy(@AuthenticationPrincipal User user) {
        requireUser(user);
        return Result.success(service.listForUser(user.getId()));
    }

    @PutMapping("/{code}/config")
    @Operation(summary = "更新单个数据源配置 (scope=user 默认/platform 管理员)")
    public Result<DataSourceVO> updateConfig(@PathVariable String code,
                                             @RequestBody UpdateDataSourceRequest req,
                                             @AuthenticationPrincipal User user) {
        requireUser(user);
        log.info("[v2] 更新数据源配置: code={}, userId={}, scope={}", code, user.getId(), req.getScope());
        return Result.success(service.updateConfig(user.getId(), code, req));
    }

    @PostMapping("/{code}/test")
    @Operation(summary = "测试数据源连通性 (使用合并后的用户+平台配置)")
    public Result<Map<String, Object>> test(@PathVariable String code,
                                            @AuthenticationPrincipal User user) {
        requireUser(user);
        boolean ok = service.testConnectivity(user.getId(), code);
        Map<String, Object> body = new HashMap<>();
        body.put("code", code);
        body.put("healthy", ok);
        return Result.success(body);
    }

    @PostMapping("/{code}/enable")
    @Operation(summary = "启用/禁用单个数据源")
    public Result<DataSourceVO> setEnabled(@PathVariable String code,
                                           @RequestParam boolean enabled,
                                           @RequestParam(defaultValue = "user") String scope,
                                           @AuthenticationPrincipal User user) {
        requireUser(user);
        return Result.success(service.setEnabled(user.getId(), code, enabled, scope));
    }

    @PostMapping("/{code}/sync")
    @Operation(summary = "手动触发单数据源同步 (异步)")
    public Result<Map<String, Object>> triggerSync(@PathVariable String code,
                                                   @RequestBody TriggerSyncRequest req,
                                                   @AuthenticationPrincipal User user) {
        requireUser(user);
        int n = service.triggerSync(user.getId(), code, req.getProjectId(), req.getKeywords());
        Map<String, Object> body = new HashMap<>();
        body.put("code", code);
        body.put("projectId", req.getProjectId());
        body.put("queuedKeywords", n);
        body.put("message", "同步任务已下发, 进度可通过 /ws/datasources/sync 订阅");
        return Result.success(body);
    }

    @PostMapping("/{code}/preview")
    @Operation(summary = "单源单关键词实时试抓 (不入库, 用于验证爬虫结果)")
    public Result<CrawlPreviewVO> preview(@PathVariable String code,
                                          @RequestBody CrawlPreviewRequest req,
                                          @AuthenticationPrincipal User user) {
        requireUser(user);
        int days = req.getDays() == null ? 7 : req.getDays();
        return Result.success(service.previewCrawl(user.getId(), code, req.getKeyword(), days));
    }

    @PostMapping(value = "/custom_upload/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "上传 CSV 导入自定义趋势数据")
    public Result<CsvImportVO> importCsv(@RequestParam Long projectId,
                                         @RequestPart("file") MultipartFile file,
                                         @AuthenticationPrincipal User user) {
        requireUser(user);
        return Result.success(service.importCsv(user.getId(), projectId, file));
    }

    @GetMapping("/custom_upload/template")
    @Operation(summary = "下载自定义趋势数据 CSV 模板")
    public ResponseEntity<byte[]> downloadTemplate(@AuthenticationPrincipal User user) {
        requireUser(user);
        byte[] content = ("\uFEFF" + service.csvTemplate()).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=marketai-trend-template.csv")
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .body(content);
    }

    @GetMapping("/sync-logs")
    @Operation(summary = "查询同步日志 (分页)")
    public Result<List<DataSyncLog>> syncLogs(@RequestParam(required = false) String code,
                                              @RequestParam(defaultValue = "1") int page,
                                              @RequestParam(defaultValue = "20") int size,
                                              @AuthenticationPrincipal User user) {
        requireUser(user);
        return Result.success(service.recentLogs(code, page, size));
    }

    @GetMapping("/stats")
    @Operation(summary = "数据源统计 (今日同步/错误率/数据质量)")
    public Result<SourceStatsVO> stats(@AuthenticationPrincipal User user) {
        requireUser(user);
        return Result.success(service.stats());
    }

    private void requireUser(User user) {
        if (user == null) throw new BusinessException(ResultCode.UNAUTHORIZED);
    }
}
