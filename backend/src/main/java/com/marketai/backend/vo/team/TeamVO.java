package com.marketai.backend.vo.team;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 团队摘要响应体, role 为当前用户在团队中的角色, active 表示是否为当前激活团队。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TeamVO {

    private Long id;

    private String name;

    private String description;

    private Long ownerUserId;

    private String plan;

    private TeamBrandConfig brandConfig;

    private String role;

    private Integer memberCount;

    private Boolean active;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
