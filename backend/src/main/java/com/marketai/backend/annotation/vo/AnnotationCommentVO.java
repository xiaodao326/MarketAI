package com.marketai.backend.annotation.vo;

import com.marketai.backend.common.vo.UserBriefVO;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 批注评论响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnnotationCommentVO {

    private Long id;

    private Long annotationId;

    private UserBriefVO author;

    /** Markdown 原文 */
    private String content;

    private List<UserBriefVO> mentionedUsers;

    /** 是否由 AI 生成 */
    private boolean aiGenerated;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
