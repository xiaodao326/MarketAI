package com.marketai.backend.security;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;

/**
 * 按 {@link RequireRole} 声明的角色层级校验团队权限。
 * 无团队上下文时由 {@link TeamContextHolder#currentRole()} 抛出 8010。
 */
@Aspect
@Component
public class RequireRoleAspect {

    @Around("@annotation(requireRole)")
    public Object checkRole(ProceedingJoinPoint joinPoint, RequireRole requireRole) throws Throwable {
        Role currentRole = TeamContextHolder.currentRole();
        if (!currentRole.atLeast(requireRole.value())) {
            throw new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN);
        }
        return joinPoint.proceed();
    }
}
