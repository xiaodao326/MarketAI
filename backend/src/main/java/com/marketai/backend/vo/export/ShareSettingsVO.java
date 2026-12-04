package com.marketai.backend.vo.export;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 分享设置响应：只暴露链接、token、权限与是否设置密码。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShareSettingsVO {

    private String shareUrl;

    private String token;

    private String permission;

    /** 是否设置了分享密码，不返回密码哈希 */
    private boolean hasPassword;
}
