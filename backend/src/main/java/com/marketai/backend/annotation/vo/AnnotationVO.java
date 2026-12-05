package com.marketai.backend.annotation.vo;

import com.marketai.backend.common.vo.UserBriefVO;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 批注响应，包含评论线程。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnnotationVO {

    private Long id;

    private Long reportId;

    private Long userId;

    private UserBriefVO author;

    private String blockId;

    private AnnotationSelectionVO selection;

    private String highlightType;

    private String status;

    private UserBriefVO resolvedBy;

    private LocalDateTime resolvedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    private List<AnnotationCommentVO> comments;
}
