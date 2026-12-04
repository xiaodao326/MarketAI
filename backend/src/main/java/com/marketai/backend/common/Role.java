package com.marketai.backend.common;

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
}
