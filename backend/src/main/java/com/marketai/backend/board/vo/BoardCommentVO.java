package com.marketai.backend.board.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 看板评论视图对象。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BoardCommentVO {

    private Long id;

    private Long taskId;

    /** 评论作者 */
    private BoardUserVO author;

    /** Markdown 原文 */
    private String content;

    /** 被提及用户简要信息，按存储顺序 */
    private List<BoardUserVO> mentionedUsers;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
