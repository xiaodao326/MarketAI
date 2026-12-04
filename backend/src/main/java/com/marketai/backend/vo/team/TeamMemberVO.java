package com.marketai.backend.vo.team;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 团队成员响应体。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TeamMemberVO {

    private Long userId;

    private String nickname;

    private String email;

    private String avatarUrl;

    private String role;

    private String status;

    private LocalDateTime joinedAt;

    private LocalDateTime invitedAt;
}
