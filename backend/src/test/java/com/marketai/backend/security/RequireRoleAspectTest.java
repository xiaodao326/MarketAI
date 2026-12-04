package com.marketai.backend.security;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Role;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("团队角色切面单元测试")
class RequireRoleAspectTest {

    private final RequireRoleAspect aspect = new RequireRoleAspect();

    @AfterEach
    void tearDown() {
        TeamContextHolder.clear();
    }

    @Test
    @DisplayName("方法级 admin 满足 ADMIN 要求并执行目标方法")
    void shouldAllowAdminForMethodAnnotation() throws Throwable {
        TeamContextHolder.set(new TeamContextHolder.TeamContext(1L, 2L, Role.ADMIN));
        ProceedingJoinPoint joinPoint = joinPointFor(method("adminOnly"), null);
        when(joinPoint.proceed()).thenReturn("ok");

        Object result = aspect.checkRole(joinPoint);

        assertThat(result).isEqualTo("ok");
        verify(joinPoint).proceed();
    }

    @Test
    @DisplayName("方法级 editor 不满足 ADMIN 要求，返回 8004")
    void shouldRejectEditorForAdmin() throws Throwable {
        TeamContextHolder.set(new TeamContextHolder.TeamContext(1L, 2L, Role.EDITOR));
        ProceedingJoinPoint joinPoint = joinPointFor(method("adminOnly"), null);

        BusinessException error = catchThrowableOfType(
                () -> aspect.checkRole(joinPoint), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8004);
        verify(joinPoint, never()).proceed();
    }

    @Test
    @DisplayName("方法级 editor 满足 EDITOR 要求")
    void shouldAllowEditorForEditor() throws Throwable {
        TeamContextHolder.set(new TeamContextHolder.TeamContext(1L, 2L, Role.EDITOR));
        ProceedingJoinPoint joinPoint = joinPointFor(method("editorOnly"), null);
        when(joinPoint.proceed()).thenReturn("ok");

        Object result = aspect.checkRole(joinPoint);

        assertThat(result).isEqualTo("ok");
    }

    @Test
    @DisplayName("类级 ADMIN 注解生效")
    void shouldApplyClassLevelAnnotation() throws Throwable {
        TeamContextHolder.set(new TeamContextHolder.TeamContext(1L, 2L, Role.ADMIN));
        ProceedingJoinPoint joinPoint = joinPointFor(
                ClassLevelSample.class.getMethod("any"), new ClassLevelSample());
        when(joinPoint.proceed()).thenReturn("ok");

        Object result = aspect.checkRole(joinPoint);

        assertThat(result).isEqualTo("ok");
        verify(joinPoint).proceed();
    }

    @Test
    @DisplayName("类级 ADMIN 注解对 editor 返回 8004")
    void shouldRejectEditorForClassLevelAnnotation() throws Throwable {
        TeamContextHolder.set(new TeamContextHolder.TeamContext(1L, 2L, Role.EDITOR));
        ProceedingJoinPoint joinPoint = joinPointFor(
                ClassLevelSample.class.getMethod("any"), new ClassLevelSample());

        BusinessException error = catchThrowableOfType(
                () -> aspect.checkRole(joinPoint), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8004);
        verify(joinPoint, never()).proceed();
    }

    @Test
    @DisplayName("无团队上下文返回 8010")
    void shouldRejectWithoutContext() throws Throwable {
        ProceedingJoinPoint joinPoint = joinPointFor(method("adminOnly"), null);

        BusinessException error = catchThrowableOfType(
                () -> aspect.checkRole(joinPoint), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8010);
        verify(joinPoint, never()).proceed();
    }

    private Method method(String name) throws NoSuchMethodException {
        return Sample.class.getMethod(name);
    }

    private ProceedingJoinPoint joinPointFor(Method method, Object target) {
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        MethodSignature signature = mock(MethodSignature.class);
        when(joinPoint.getSignature()).thenReturn(signature);
        when(signature.getMethod()).thenReturn(method);
        if (target != null) {
            when(joinPoint.getTarget()).thenReturn(target);
        }
        return joinPoint;
    }

    /** 仅用于获取方法上的注解实例。 */
    static class Sample {

        @RequireRole(Role.ADMIN)
        public void adminOnly() {
        }

        @RequireRole(Role.EDITOR)
        public void editorOnly() {
        }
    }

    /** 仅用于验证类级注解。 */
    @RequireRole(Role.ADMIN)
    static class ClassLevelSample {

        public void any() {
        }
    }
}
