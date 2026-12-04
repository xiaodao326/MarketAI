package com.marketai.backend.dto.team;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 批量邀请成员请求, 一次 1-20 个邮箱。
 * 邮箱格式错误整体返回 400; 单个邮箱的业务失败在逐条结果中返回。
 */
@Data
public class InviteMembersRequest {

    @NotEmpty(message = "邀请邮箱不能为空")
    @Size(min = 1, max = 20, message = "每次邀请 1-20 个邮箱")
    private List<@NotBlank(message = "邮箱不能为空") @Email(message = "邮箱格式不正确")
            @Size(max = 100, message = "邮箱长度不能超过 100 个字符") String> emails;

    @NotBlank(message = "角色不能为空")
    @Pattern(regexp = "admin|editor|viewer", message = "角色只能是 admin/editor/viewer")
    private String role;
}
