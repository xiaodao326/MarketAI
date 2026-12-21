package com.marketai.backend.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.marketai.backend.ai.datasource.CollectorService;
import com.marketai.backend.ai.datasource.DataSourceManagementService;
import com.marketai.backend.ai.datasource.dto.ResolvedSource;
import com.marketai.backend.common.AdminChecker;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.dto.datasource.CrawlPreviewRequest;
import com.marketai.backend.dto.datasource.ToggleDataSourceRequest;
import com.marketai.backend.dto.datasource.UpdateDataSourceConfigRequest;
import com.marketai.backend.dto.datasource.UpdateUserDataSourceRequest;
import com.marketai.backend.entity.User;
import com.marketai.backend.vo.datasource.CrawlPreviewVO;
import com.marketai.backend.vo.datasource.DataSourceStatsVO;
import com.marketai.backend.vo.datasource.DataSourceTestResultVO;
import com.marketai.backend.vo.datasource.DataSourceVO;
import com.marketai.backend.vo.datasource.SyncLogVO;
import com.marketai.backend.vo.datasource.UserDataSourceVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 数据源管理 V2 接口：全局/用户配置、连通性测试、启停、手动同步、同步日志与统计。
 *
 * <p>本控制器只做参数与权限校验，业务逻辑全部委托给 {@link DataSourceManagementService}
 * 与 {@link CollectorService}。</p>
 */
@RestController
@RequestMapping("/api/v2/datasources")
@RequiredArgsConstructor
@Tag(name = "数据源管理", description = "多数据源的配置、启停、同步与统计")
public class DataSourceV2Controller {

    private final DataSourceManagementService managementService;
    private final CollectorService collectorService;
    private final AdminChecker adminChecker;

    @GetMapping
    @Operation(summary = "所有数据源 (仅管理员)", description = "查询全部数据源及状态，配置已脱敏")
    public Result<List<DataSourceVO>> listAll(@AuthenticationPrincipal User user) {
        checkAuth(user);
        checkAdmin(user);
        return Result.success(managementService.listAll());
    }

    @GetMapping("/my")
    @Operation(summary = "我的数据源", description = "查询当前用户视角的数据源配置与有效启用状态")
    public Result<List<UserDataSourceVO>> listMy(@AuthenticationPrincipal User user) {
        checkAuth(user);
        return Result.success(managementService.listMy(user.getId()));
    }

    @PutMapping("/{code}/config")
    @Operation(summary = "更新全局配置 (仅管理员)", description = "更新数据源全局配置与同步间隔")
    public Result<DataSourceVO> updateGlobalConfig(@AuthenticationPrincipal User user,
                                                   @PathVariable String code,
                                                   @RequestBody UpdateDataSourceConfigRequest request) {
        checkAuth(user);
        checkAdmin(user);
        return Result.success(managementService.updateGlobalConfig(code, request));
    }

    @PutMapping("/{code}/my")
    @Operation(summary = "更新我的配置", description = "新增或更新当前用户的数据源配置")
    public Result<UserDataSourceVO> updateMyConfig(@AuthenticationPrincipal User user,
                                                   @PathVariable String code,
                                                   @RequestBody UpdateUserDataSourceRequest request) {
        checkAuth(user);
        return Result.success(managementService.updateMyConfig(user.getId(), code, request));
    }

    @PostMapping("/{code}/my/test")
    @Operation(summary = "测试我的数据源凭据", description = "用当前用户保存的凭据测试连通性，不会读取其他用户配置")
    public Result<DataSourceTestResultVO> testMyConfig(@AuthenticationPrincipal User user,
                                                       @PathVariable String code) {
        checkAuth(user);
        return Result.success(managementService.testMyConfig(user.getId(), code));
    }

    @PostMapping("/{code}/test")
    @Operation(summary = "连通性测试 (仅管理员)", description = "用全局配置测试数据源连通性并返回耗时")
    public Result<DataSourceTestResultVO> test(@AuthenticationPrincipal User user,
                                               @PathVariable String code) {
        checkAuth(user);
        checkAdmin(user);
        return Result.success(managementService.test(code));
    }

    @PostMapping("/{code}/preview")
    @Operation(summary = "实时试抓预览 (仅管理员)", description = "单源单关键词实时试抓并返回趋势点与原始证据，不写入数据库")
    public Result<CrawlPreviewVO> preview(@AuthenticationPrincipal User user,
                                          @PathVariable String code,
                                          @RequestBody CrawlPreviewRequest request) {
        checkAuth(user);
        checkAdmin(user);
        String keyword = request == null ? null : request.getKeyword();
        int days = (request == null || request.getDays() == null) ? 7 : request.getDays();
        return Result.success(managementService.previewCrawl(user.getId(), code, keyword, days));
    }

    @PostMapping("/{code}/enable")
    @Operation(summary = "启用/禁用数据源 (仅管理员)", description = "无连接器的数据源禁止启用")
    public Result<DataSourceVO> toggle(@AuthenticationPrincipal User user,
                                       @PathVariable String code,
                                       @RequestBody ToggleDataSourceRequest request) {
        checkAuth(user);
        checkAdmin(user);
        if (request == null || request.getEnabled() == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
        return Result.success(managementService.toggle(code, request.getEnabled()));
    }

    @PostMapping("/{code}/sync")
    @Operation(summary = "手动触发同步", description = "带 projectId 时同步指定项目；不带时仅管理员可全量同步")
    public Result<String> sync(@AuthenticationPrincipal User user,
                               @PathVariable String code,
                               @RequestParam(required = false) Long projectId) {
        checkAuth(user);
        if (projectId != null) {
            // 项目级同步：校验项目团队/editor 角色，并使用项目团队 owner 视角的有效配置
            Optional<ResolvedSource> resolved = managementService.resolveForProject(code, projectId);
            assertSyncable(resolved);
            if (!collectorService.triggerProjectSourceAsync(projectId, code, "manual")) {
                throw new BusinessException(ResultCode.DATASOURCE_SYNC_RUNNING);
            }
        } else {
            // 全量同步会对所有项目生效，仅管理员可触发
            checkAdmin(user);
            Optional<ResolvedSource> resolved = managementService.resolve(code, null);
            assertSyncable(resolved);
            if (!collectorService.triggerSourceAsync(code, "manual")) {
                throw new BusinessException(ResultCode.DATASOURCE_SYNC_RUNNING);
            }
        }
        return Result.success("同步任务已触发");
    }

    @GetMapping("/sync-logs")
    @Operation(summary = "同步日志", description = "管理员查看全部日志，普通用户仅查看自己项目的日志")
    public Result<Map<String, Object>> syncLogs(@AuthenticationPrincipal User user,
                                                @RequestParam(defaultValue = "1") int page,
                                                @RequestParam(defaultValue = "20") int size,
                                                @RequestParam(required = false) Long sourceId,
                                                @RequestParam(required = false) Long projectId,
                                                @RequestParam(required = false) String status) {
        checkAuth(user);
        // 收敛分页参数，避免负数页码或超大 size 拖垮数据库
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, size));
        Page<SyncLogVO> result = managementService.listLogs(
                user.getId(), adminChecker.isAdmin(user), safePage, safeSize, sourceId, projectId, status);
        return Result.success(Map.of(
                "records", result.getRecords(),
                "total", result.getTotal(),
                "page", result.getCurrent(),
                "size", result.getSize(),
                "pages", result.getPages()
        ));
    }

    @GetMapping("/stats")
    @Operation(summary = "数据源统计 (仅管理员)", description = "统计今日同步、近 N 天成功率与逐源明细")
    public Result<DataSourceStatsVO> stats(@AuthenticationPrincipal User user,
                                           @RequestParam(defaultValue = "7") int days) {
        checkAuth(user);
        checkAdmin(user);
        if (days < 1 || days > 365) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
        return Result.success(managementService.stats(days));
    }

    // ── 内部方法 ──────────────────────────────────────────────

    /**
     * 校验登录态。
     */
    private void checkAuth(User user) {
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
    }

    /**
     * 要求当前用户为管理员。
     */
    private void checkAdmin(User user) {
        if (!adminChecker.isAdmin(user)) {
            throw new BusinessException(ResultCode.FORBIDDEN);
        }
    }

    /**
     * 校验数据源可同步：不存在抛 6001，未启用抛 6006。
     */
    private void assertSyncable(Optional<ResolvedSource> resolved) {
        if (resolved.isEmpty()) {
            throw new BusinessException(ResultCode.DATASOURCE_NOT_FOUND);
        }
        if (!resolved.get().isEnabled()) {
            throw new BusinessException(ResultCode.DATASOURCE_DISABLED);
        }
    }
}
