package com.marketai.backend.board.support;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;

import java.util.Set;

/**
 * 看板任务枚举值与校验/归一化工具。
 * <p>枚举值必须与数据库注释和前端一致，非法值统一返回 PARAM_ERROR。</p>
 */
public final class BoardTaskValues {

    public static final String STATUS_TODO = "todo";
    public static final String STATUS_DONE = "done";
    public static final String DEFAULT_CATEGORY = "research";
    public static final String DEFAULT_PRIORITY = "normal";

    /** 四列状态 */
    public static final Set<String> STATUSES = Set.of(STATUS_TODO, "in_progress", "review", STATUS_DONE);

    /** 任务分类 */
    public static final Set<String> CATEGORIES = Set.of(
            DEFAULT_CATEGORY, "competitor", "persona", "strategy", "report", "tech", "custom");

    /** 优先级 */
    public static final Set<String> PRIORITIES = Set.of("low", DEFAULT_PRIORITY, "high", "urgent");

    private BoardTaskValues() {
    }

    /**
     * null 或空白字符串回退为默认值，非空值去除首尾空白。
     */
    public static String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    /**
     * 校验状态/分类/优先级，任一非法即抛 PARAM_ERROR(400)。
     */
    public static void validateOrThrow(String status, String category, String priority) {
        if (status == null || !STATUSES.contains(status)) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
        if (category == null || !CATEGORIES.contains(category)) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
        if (priority == null || !PRIORITIES.contains(priority)) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
    }
}
