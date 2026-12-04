package com.marketai.backend.dto.export;

import lombok.Data;

/**
 * 更新分享请求。
 * <p>permission 为 null 时保持原值；password 为 null 保持、空字符串清除、非空替换。</p>
 */
@Data
public class ShareUpdateRequest {

    /** 分享权限，仅支持 view */
    private String permission;

    /** 分享密码：null 保持，空字符串清除，非空替换 */
    private String password;
}
