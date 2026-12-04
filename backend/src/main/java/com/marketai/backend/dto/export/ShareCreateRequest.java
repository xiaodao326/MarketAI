package com.marketai.backend.dto.export;

import lombok.Data;

/**
 * 创建分享请求：权限当前仅支持 view，密码可选。
 */
@Data
public class ShareCreateRequest {

    /** 分享权限，仅支持 view */
    private String permission;

    /** 分享密码，空或 null 表示不设密码 */
    private String password;
}
