package com.marketai.backend.board.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 活动流日志，由看板写操作事件异步落库。
 * <p>metadata 以 JSON 字符串存储，由 Service 用 ObjectMapper 解析。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("activity_logs")
public class ActivityLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long teamId;

    /** 操作用户 ID，系统活动为 null */
    private Long userId;

    /** user/ai/system */
    private String actorType;

    /** created/updated/moved/commented/completed/assigned/deleted/mentioned */
    private String action;

    /** 本阶段为 task */
    private String entityType;

    private Long entityId;

    /** 变更详情 JSON */
    private String metadata;

    private LocalDateTime createdAt;
}
