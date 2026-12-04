package com.marketai.backend.common;

import java.util.Locale;

/**
 * 团队角色, 权限层级 ADMIN > EDITOR > VIEWER。
 */
public enum Role {

    VIEWER(1),
    EDITOR(2),
    ADMIN(3);

    private final int rank;

    Role(int rank) {
        this.rank = rank;
    }

    /**
     * 当前角色是否不低于目标角色。
     * 例如 EDITOR.atLeast(VIEWER) = true, VIEWER.atLeast(EDITOR) = false。
     */
    public boolean atLeast(Role other) {
        return rank >= other.rank;
    }

    /**
     * 解析数据库中的小写角色值 (admin/editor/viewer)。
     * 空值或非法值视为参数错误, 避免脏数据静默降级为某个角色。
     */
    public static Role fromDbValue(String value) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
        try {
            return Role.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
    }
}
