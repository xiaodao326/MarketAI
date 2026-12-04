package com.marketai.backend.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.dto.report.CreateReportRequest;
import com.marketai.backend.dto.report.UpdateReportRequest;
import com.marketai.backend.entity.User;
import com.marketai.backend.security.RequireRole;
import com.marketai.backend.service.ReportService;
import com.marketai.backend.vo.report.ReportSummaryVO;
import com.marketai.backend.vo.report.ReportVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 报告接口：报告按团队隔离，删除即归档。
 */
@RestController
@RequestMapping("/api/v1/reports")
@RequiredArgsConstructor
@Tag(name = "报告", description = "报告 CRUD")
public class ReportController {

    private final ReportService reportService;

    @PostMapping
    @RequireRole(Role.EDITOR)
    @Operation(summary = "创建报告")
    public Result<ReportVO> create(@AuthenticationPrincipal User user,
                                   @Valid @RequestBody CreateReportRequest request) {
        checkAuth(user);
        return Result.success(reportService.create(user.getId(), request));
    }

    @GetMapping
    @Operation(summary = "报告列表", description = "分页查询当前用户的报告,支持项目、状态、关键词和模板筛选")
    public Result<Map<String, Object>> list(@AuthenticationPrincipal User user,
                                            @RequestParam(defaultValue = "1") int page,
                                            @RequestParam(defaultValue = "12") int size,
                                            @RequestParam(required = false) Long projectId,
                                            @RequestParam(required = false) String status,
                                            @RequestParam(required = false) String keyword,
                                            @RequestParam(required = false) String templateCode) {
        checkAuth(user);
        Page<ReportSummaryVO> result = reportService.list(
                user.getId(), page, size, projectId, status, keyword, templateCode);
        return Result.success(Map.of(
                "records", result.getRecords(),
                "total", result.getTotal(),
                "page", result.getCurrent(),
                "size", result.getSize(),
                "pages", result.getPages()
        ));
    }

    @GetMapping("/{id}")
    @Operation(summary = "报告详情")
    public Result<ReportVO> detail(@AuthenticationPrincipal User user,
                                   @PathVariable Long id) {
        checkAuth(user);
        return Result.success(reportService.getDetail(user.getId(), id));
    }

    @PutMapping("/{id}")
    @RequireRole(Role.EDITOR)
    @Operation(summary = "更新报告")
    public Result<ReportVO> update(@AuthenticationPrincipal User user,
                                   @PathVariable Long id,
                                   @Valid @RequestBody UpdateReportRequest request) {
        checkAuth(user);
        return Result.success(reportService.update(user.getId(), id, request));
    }

    @DeleteMapping("/{id}")
    @RequireRole(Role.EDITOR)
    @Operation(summary = "归档报告", description = "删除即归档")
    public Result<Void> delete(@AuthenticationPrincipal User user,
                               @PathVariable Long id) {
        checkAuth(user);
        reportService.archive(user.getId(), id);
        return Result.success();
    }

    private void checkAuth(User user) {
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
    }
}
