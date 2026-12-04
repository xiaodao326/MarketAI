package com.marketai.backend.dto.team;

import com.marketai.backend.vo.team.TeamBrandConfig;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 更新团队请求, 字段均可空; 为 null 表示不修改。
 */
@Data
public class UpdateTeamRequest {

    @NotBlank(message = "团队名称不能为空")
    @Size(max = 100, message = "团队名称最长100个字符")
    private String name;

    @Size(max = 2000, message = "团队描述最长2000个字符")
    private String description;

    @Pattern(regexp = "free|growth|enterprise", message = "套餐只能是 free/growth/enterprise")
    private String plan;

    @Valid
    private TeamBrandConfig brandConfig;
}
