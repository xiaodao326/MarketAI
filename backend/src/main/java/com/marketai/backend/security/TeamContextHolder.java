package com.marketai.backend.security;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;

/**
 * 当前请求的团队上下文。
 * 由 {@link TeamSecurityFilter} 在认证之后写入, 请求结束时必须 {@link #clear()}。
 */
public final class TeamContextHolder {

    public record TeamContext(Long userId, Long teamId, Role role) {
    }

    private static final ThreadLocal<TeamContext> HOLDER = new ThreadLocal<>();

    private TeamContextHolder() {
    }

    public static void set(TeamContext context) {
        HOLDER.set(context);
    }

    public static TeamContext get() {
        return HOLDER.get();
    }

    /** 无团队上下文时返回 8010, 提示用户先选择或创建团队。 */
    public static Long currentTeamId() {
        return requireContext().teamId();
    }

    /** 无团队上下文时返回 8010, 提示用户先选择或创建团队。 */
    public static Role currentRole() {
        return requireContext().role();
    }

    public static void clear() {
        HOLDER.remove();
    }

    private static TeamContext requireContext() {
        TeamContext context = HOLDER.get();
        if (context == null) {
            throw new BusinessException(ResultCode.TEAM_REQUIRED);
        }
        return context;
    }
}
