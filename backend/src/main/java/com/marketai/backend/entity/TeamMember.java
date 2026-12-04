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
 * 团队成员实体 (team_members)
 * (team_id, user_id) 唯一; 移除成员保留记录, 仅把 status 置为 removed 作为审计。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("team_members")
public class TeamMember {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long teamId;

    private Long userId;

    /** 团队角色: admin/editor/viewer */
    private String role;

    /** 成员状态: active/invited/removed */
    private String status;

    private LocalDateTime joinedAt;

    private LocalDateTime invitedAt;

    private LocalDateTime removedAt;
}
