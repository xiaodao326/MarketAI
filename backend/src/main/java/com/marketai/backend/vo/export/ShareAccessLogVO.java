package com.marketai.backend.vo.export;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 分享访问日志响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShareAccessLogVO {

    private Long id;

    private String ip;

    private String userAgent;

    private String referer;

    /** success/password_required/password_invalid */
    private String status;

    private LocalDateTime createdAt;
}
