package com.marketai.backend.board.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 看板任务视图对象。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BoardTaskVO {

    private Long id;

    private Long projectId;

    private Long parentTaskId;

    private String title;

    private String description;

    private String status;

    private String category;

    private String priority;

    private BoardUserVO assignee;

    private BoardUserVO createdBy;

    private LocalDate dueDate;

    private Integer position;

    private Boolean aiAssisted;

    private Long relatedReportId;

    private Long relatedPersonaId;

    private Long relatedCompetitorId;

    private LocalDateTime completedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    private long commentCount;

    private long subtaskCount;
}
