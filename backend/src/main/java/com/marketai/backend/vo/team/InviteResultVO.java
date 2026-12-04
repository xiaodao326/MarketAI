package com.marketai.backend.vo.team;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 批量邀请中单个邮箱的处理结果。
 * 单条失败不影响其他邮箱, 失败时返回错误码与提示。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InviteResultVO {

    private String email;

    private Boolean success;

    private Long invitationId;

    private String inviteUrl;

    private Integer errorCode;

    private String errorMessage;
}
