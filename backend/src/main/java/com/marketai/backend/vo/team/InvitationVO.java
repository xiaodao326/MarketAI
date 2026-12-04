package com.marketai.backend.vo.team;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 团队邀请列表项。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InvitationVO {

    private Long id;

    private String email;

    private String role;

    private String status;

    private LocalDateTime expiresAt;

    /** 邀请链接, 由 inviteBaseUrl + token 拼装 */
    private String inviteUrl;

    private LocalDateTime createdAt;
}
