package com.marketai.backend.controller;

import com.marketai.backend.common.Result;
import com.marketai.backend.service.export.ShareLinkService;
import com.marketai.backend.vo.export.ShareRenderVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 公开分享页接口：按 token 渲染只读报告，密码通过 X-Share-Password 传入。
 */
@RestController
@RequestMapping("/api/v2/share")
@RequiredArgsConstructor
@Tag(name = "公开分享", description = "无需登录的只读分享页")
public class SharePublicController {

    private final ShareLinkService shareLinkService;

    @GetMapping("/{token}")
    @Operation(summary = "访问分享链接", description = "需要密码时返回 7009，密码错误返回 7010")
    public ResponseEntity<Result<ShareRenderVO>> view(
            @PathVariable String token,
            @RequestHeader(value = "X-Share-Password", required = false) String password,
            HttpServletRequest request) {
        ShareRenderVO rendered = shareLinkService.renderPublic(
                token, password, resolveIp(request),
                request.getHeader(HttpHeaders.USER_AGENT),
                request.getHeader(HttpHeaders.REFERER));
        return ResponseEntity.ok()
                // 分享内容按密码/权限动态变化，禁止任何缓存
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(Result.success(rendered));
    }

    /**
     * 优先取 X-Forwarded-For 首个地址，否则使用连接远端地址。
     */
    private String resolveIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            String first = forwarded.split(",")[0].trim();
            if (StringUtils.hasText(first)) {
                return first;
            }
        }
        return request.getRemoteAddr();
    }
}
