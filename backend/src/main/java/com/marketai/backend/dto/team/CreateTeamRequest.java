package com.marketai.backend.dto.team;

import com.marketai.backend.vo.team.TeamBrandConfig;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 创建团队请求。
 */
@Data
public class CreateTeamRequest {

    @NotBlank(message = "团队名称不能为空")
    @Size(max = 100, message = "团队名称最长100个字符")
    private String name;

    @Size(max = 2000, message = "团队描述最长2000个字符")
    private String description;

    @Valid
    private TeamBrandConfig brandConfig;
}
