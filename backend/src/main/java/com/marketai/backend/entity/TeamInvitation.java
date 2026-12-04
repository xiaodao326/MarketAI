package com.marketai.backend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 团队邀请实体 (team_invitations)
 * token 唯一, 默认 7 天过期; 未注册邮箱可通过邀请链接加入团队。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("team_invitations")
public class TeamInvitation {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long teamId;

    /** 受邀邮箱 */
    private String email;

    /** 受邀角色: admin/editor/viewer */
    private String role;

    /** 32 字节 URL-safe 邀请 token */
    private String token;

    /** 邀请人用户 ID */
    private Long invitedByUserId;

    /** 邀请状态: pending/accepted/expired/revoked */
    private String status;

    private LocalDateTime expiresAt;

    private LocalDateTime createdAt;

    private LocalDateTime acceptedAt;
}
