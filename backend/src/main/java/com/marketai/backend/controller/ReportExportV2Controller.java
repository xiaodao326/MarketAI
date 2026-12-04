package com.marketai.backend.controller;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.dto.export.ExportReportRequest;
import com.marketai.backend.entity.ReportExportTask;
import com.marketai.backend.entity.User;
import com.marketai.backend.security.RequireRole;
import com.marketai.backend.service.export.ReportExportService;
import com.marketai.backend.vo.export.ExportTaskVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/**
 * 报告导出 V2 接口：创建异步任务、查询状态、按 token 下载文件。
 *
 * <p>创建导出要求同团队 viewer 及以上角色；任务查询仅任务创建者可见；
 * 下载接口公开，但依赖不可猜且有时效的 downloadToken。</p>
 */
@RestController
@RequestMapping("/api/v2/reports")
@RequiredArgsConstructor
@Tag(name = "报告导出", description = "异步导出 PDF/PPT/Excel 与文件下载")
public class ReportExportV2Controller {

    private final ReportExportService exportService;

    @PostMapping("/{id}/export")
    @RequireRole(Role.VIEWER)
    @Operation(summary = "创建导出任务", description = "快照当前报告内容并异步生成文件")
    public Result<ExportTaskVO> export(@AuthenticationPrincipal User user,
                                       @PathVariable Long id,
                                       @Valid @RequestBody ExportReportRequest request) {
        checkAuth(user);
        return Result.success(exportService.start(user.getId(), id, request));
    }

    @GetMapping("/{id}/exports/{taskId}")
    @Operation(summary = "查询导出任务", description = "供 WebSocket 断线或页面刷新后轮询恢复")
    public Result<ExportTaskVO> task(@AuthenticationPrincipal User user,
                                     @PathVariable Long id,
                                     @PathVariable Long taskId) {
        checkAuth(user);
        return Result.success(exportService.getTask(user.getId(), id, taskId));
    }

    @GetMapping("/exports/{token}/download")
    @Operation(summary = "下载导出文件", description = "公开 bearer 下载地址，token 不可猜且过期后失效")
    public ResponseEntity<Resource> download(@PathVariable String token) throws IOException {
        ReportExportTask task = exportService.download(token);
        Resource resource = new FileSystemResource(Path.of(task.getFilePath()));
        // RFC 5987：中文文件名使用 UTF-8 编码，空格替换为 %20
        String encodedFileName = URLEncoder.encode(task.getFileName(), StandardCharsets.UTF_8)
                .replace("+", "%20");
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(resource.contentLength())
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename*=UTF-8''" + encodedFileName)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(resource);
    }

    private void checkAuth(User user) {
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
    }
}
