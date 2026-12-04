package com.marketai.backend.vo.team;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 公开邀请预览, 不返回原始邮箱与 token。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InvitationPreviewVO {

    private String teamName;

    private String role;

    /** 脱敏邮箱, 如 a***@example.com */
    private String emailMasked;

    private String status;

    private LocalDateTime expiresAt;
}
