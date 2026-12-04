package com.marketai.backend.dto.team;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 接受邀请请求。
 */
@Data
public class AcceptInvitationRequest {

    @NotBlank(message = "邀请 token 不能为空")
    private String token;
}
