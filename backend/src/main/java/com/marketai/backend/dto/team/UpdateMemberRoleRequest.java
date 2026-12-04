package com.marketai.backend.dto.team;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

/**
 * 修改团队成员角色请求。
 */
@Data
public class UpdateMemberRoleRequest {

    @NotBlank(message = "角色不能为空")
    @Pattern(regexp = "admin|editor|viewer", message = "角色只能是 admin/editor/viewer")
    private String role;
}
