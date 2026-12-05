package com.marketai.backend.annotation.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 批注评论，content 保存 Markdown 原文。
 * <p>mentioned_users 为被提及用户 ID 数组 JSON，由 Service 用 ObjectMapper 解析。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("annotation_comments")
public class AnnotationComment {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long annotationId;

    private Long userId;

    /** Markdown 原文 */
    private String content;

    /** 被提及的用户 ID 数组 JSON */
    private String mentionedUsers;

    /** 是否由 AI 生成（AI 共识/建议评论） */
    @TableField("is_ai_generated")
    private Boolean aiGenerated;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
