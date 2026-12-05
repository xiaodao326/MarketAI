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
 * 看板任务评论，content 保存 Markdown 原文。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("board_comments")
public class BoardComment {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long taskId;

    private Long userId;

    /** Markdown 原文 */
    private String content;

    /** 被提及的用户 ID 数组 JSON，由 Service 用 ObjectMapper 解析 */
    private String mentionedUsers;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
