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

    /** 与 report_share_access_logs.ip 列宽保持一致 */
    private static final int IP_MAX_LENGTH = 45;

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
     * 解析客户端 IP，只信任代理写入的地址。
     *
     * <p>Nginx 会设置 X-Real-IP=$remote_addr，并追加 X-Forwarded-For；
     * 客户端可伪造 X-Forwarded-For 首值，因此优先 X-Real-IP，其次取 XFF 最后一跳
     * （可信代理追加的地址），最后回退 remote addr。截断到列宽，避免撞库绕过限流。</p>
     */
    private String resolveIp(HttpServletRequest request) {
        String realIp = request.getHeader("X-Real-IP");
        if (StringUtils.hasText(realIp)) {
            return truncateIp(realIp.trim());
        }

        String forwarded = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            String[] hops = forwarded.split(",");
            for (int i = hops.length - 1; i >= 0; i--) {
                String hop = hops[i].trim();
                if (StringUtils.hasText(hop)) {
                    return truncateIp(hop);
                }
            }
        }

        return truncateIp(request.getRemoteAddr());
    }

    private String truncateIp(String ip) {
        if (ip == null || ip.length() <= IP_MAX_LENGTH) {
            return ip;
        }
        return ip.substring(0, IP_MAX_LENGTH);
    }
}
