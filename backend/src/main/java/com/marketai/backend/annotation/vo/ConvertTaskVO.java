package com.marketai.backend.annotation.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 批注转看板任务的响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConvertTaskVO {

    /** 新建的看板任务 ID */
    private Long taskId;

    /** 已置为 converted_to_task 的批注（含评论） */
    private AnnotationVO annotation;
}
