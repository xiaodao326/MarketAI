package com.marketai.backend.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.dto.export.ShareCreateRequest;
import com.marketai.backend.dto.export.ShareUpdateRequest;
import com.marketai.backend.entity.User;
import com.marketai.backend.security.RequireRole;
import com.marketai.backend.service.export.ShareLinkService;
import com.marketai.backend.vo.export.ShareAccessLogVO;
import com.marketai.backend.vo.export.ShareSettingsVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 报告分享管理接口：创建/更新/关闭分享要求团队 editor 及以上；
 * 访问日志团队内 viewer 及以上可查看。
 */
@RestController
@RequestMapping("/api/v2/reports")
@RequiredArgsConstructor
@Tag(name = "报告分享", description = "分享链接、密码与访问日志")
public class ReportShareV2Controller {

    private final ShareLinkService shareLinkService;

    @PostMapping("/{id}/share")
    @RequireRole(Role.EDITOR)
    @Operation(summary = "创建分享", description = "已分享时返回现有链接，不重复生成")
    public Result<ShareSettingsVO> create(@AuthenticationPrincipal User user,
                                          @PathVariable Long id,
                                          @RequestBody(required = false) ShareCreateRequest request) {
        checkAuth(user);
        return Result.success(shareLinkService.create(user.getId(), id, request));
    }

    @PutMapping("/{id}/share")
    @RequireRole(Role.EDITOR)
    @Operation(summary = "更新分享", description = "密码 null 保持、空字符串清除、非空替换")
    public Result<ShareSettingsVO> update(@AuthenticationPrincipal User user,
                                          @PathVariable Long id,
                                          @RequestBody(required = false) ShareUpdateRequest request) {
        checkAuth(user);
        return Result.success(shareLinkService.update(user.getId(), id, request));
    }

    @DeleteMapping("/{id}/share")
    @RequireRole(Role.EDITOR)
    @Operation(summary = "关闭分享", description = "清空 token 与密码，权限回到 view")
    public Result<Void> disable(@AuthenticationPrincipal User user, @PathVariable Long id) {
        checkAuth(user);
        shareLinkService.disable(user.getId(), id);
        return Result.success();
    }

    @GetMapping("/{id}/share/access-logs")
    @RequireRole(Role.VIEWER)
    @Operation(summary = "分享访问日志", description = "团队内 viewer 及以上可查看")
    public Result<Map<String, Object>> accessLogs(@AuthenticationPrincipal User user,
                                                  @PathVariable Long id,
                                                  @RequestParam(defaultValue = "1") int page,
                                                  @RequestParam(defaultValue = "10") int size) {
        checkAuth(user);
        Page<ShareAccessLogVO> result = shareLinkService.listLogs(user.getId(), id, page, size);
        return Result.success(Map.of(
                "records", result.getRecords(),
                "total", result.getTotal(),
                "page", result.getCurrent(),
                "size", result.getSize(),
                "pages", result.getPages()
        ));
    }

    private void checkAuth(User user) {
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
    }
}
