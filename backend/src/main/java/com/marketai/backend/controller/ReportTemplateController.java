package com.marketai.backend.controller;

import com.marketai.backend.common.AdminChecker;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.dto.report.CreateReportTemplateRequest;
import com.marketai.backend.dto.report.UpdateReportTemplateRequest;
import com.marketai.backend.entity.User;
import com.marketai.backend.service.ReportTemplateService;
import com.marketai.backend.vo.report.ReportTemplateVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 报告模板接口：登录用户可读，管理员可写。
 */
@RestController
@RequestMapping("/api/v1/report-templates")
@RequiredArgsConstructor
@Tag(name = "报告模板", description = "报告模板的查询与管理")
public class ReportTemplateController {

    private final ReportTemplateService reportTemplateService;
    private final AdminChecker adminChecker;

    @GetMapping
    @Operation(summary = "模板列表")
    public Result<List<ReportTemplateVO>> list(@AuthenticationPrincipal User user) {
        checkAuth(user);
        return Result.success(reportTemplateService.listTemplates());
    }

    @GetMapping("/{id}")
    @Operation(summary = "模板详情")
    public Result<ReportTemplateVO> detail(@AuthenticationPrincipal User user,
                                           @PathVariable Long id) {
        checkAuth(user);
        return Result.success(reportTemplateService.getTemplate(id));
    }

    @PostMapping
    @Operation(summary = "创建模板", description = "仅管理员可操作")
    public Result<ReportTemplateVO> create(@AuthenticationPrincipal User user,
                                           @Valid @RequestBody CreateReportTemplateRequest request) {
        checkAuth(user);
        checkAdmin(user);
        return Result.success(reportTemplateService.createTemplate(request));
    }

    @PutMapping("/{id}")
    @Operation(summary = "更新模板", description = "仅管理员可操作，模板编码不可修改")
    public Result<ReportTemplateVO> update(@AuthenticationPrincipal User user,
                                           @PathVariable Long id,
                                           @Valid @RequestBody UpdateReportTemplateRequest request) {
        checkAuth(user);
        checkAdmin(user);
        return Result.success(reportTemplateService.updateTemplate(id, request));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除模板", description = "仅管理员可操作，内置模板与被引用模板不可删除")
    public Result<Void> delete(@AuthenticationPrincipal User user,
                               @PathVariable Long id) {
        checkAuth(user);
        checkAdmin(user);
        reportTemplateService.deleteTemplate(id);
        return Result.success();
    }

    private void checkAuth(User user) {
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
    }

    private void checkAdmin(User user) {
        if (!adminChecker.isAdmin(user)) {
            throw new BusinessException(ResultCode.FORBIDDEN);
        }
    }
}
