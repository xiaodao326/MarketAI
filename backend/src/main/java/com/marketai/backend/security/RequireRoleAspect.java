package com.marketai.backend.security;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.stereotype.Component;

/**
 * 按 {@link RequireRole} 声明的角色层级校验团队权限。
 * 同时支持方法级与类级注解, 方法级优先。
 * 无团队上下文时由 {@link TeamContextHolder#currentRole()} 抛出 8010。
 */
@Aspect
@Component
public class RequireRoleAspect {

    @Around("@annotation(com.marketai.backend.security.RequireRole) "
            + "|| @within(com.marketai.backend.security.RequireRole)")
    public Object checkRole(ProceedingJoinPoint joinPoint) throws Throwable {
        RequireRole requireRole = resolveAnnotation(joinPoint);
        if (requireRole == null) {
            return joinPoint.proceed();
        }
        Role currentRole = TeamContextHolder.currentRole();
        if (!currentRole.atLeast(requireRole.value())) {
            throw new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN);
        }
        return joinPoint.proceed();
    }

    /**
     * 方法级注解优先, 其次是目标类上的注解。
     */
    private RequireRole resolveAnnotation(ProceedingJoinPoint joinPoint) {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        RequireRole methodAnnotation = signature.getMethod().getAnnotation(RequireRole.class);
        if (methodAnnotation != null) {
            return methodAnnotation;
        }
        Class<?> targetClass = joinPoint.getTarget() != null
                ? AopUtils.getTargetClass(joinPoint.getTarget())
                : signature.getDeclaringType();
        return AnnotationUtils.findAnnotation(targetClass, RequireRole.class);
    }
}
