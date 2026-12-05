package com.marketai.backend.board.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 活动流条目，actor 为操作者简要信息，metadata 为解析后的变更详情。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ActivityLogVO {

    private Long id;

    private Long teamId;

    private Long actorId;

    private BoardUserVO actor;

    /** user/ai/system */
    private String actorType;

    private String action;

    private String entityType;

    private Long entityId;

    private Map<String, Object> metadata;

    private LocalDateTime createdAt;
}
