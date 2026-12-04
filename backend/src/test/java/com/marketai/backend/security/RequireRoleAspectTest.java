package com.marketai.backend.security;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Role;
import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
    @DisplayName("admin 满足 ADMIN 要求并执行目标方法")
    void shouldAllowAdmin() throws Throwable {
        TeamContextHolder.set(new TeamContextHolder.TeamContext(1L, 2L, Role.ADMIN));
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        when(joinPoint.proceed()).thenReturn("ok");

        Object result = aspect.checkRole(joinPoint, annotation("adminOnly"));

        assertThat(result).isEqualTo("ok");
        verify(joinPoint).proceed();
    }

    @Test
    @DisplayName("editor 不满足 ADMIN 要求，返回 8004")
    void shouldRejectEditorForAdmin() throws Throwable {
        TeamContextHolder.set(new TeamContextHolder.TeamContext(1L, 2L, Role.EDITOR));
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);

        BusinessException error = catchThrowableOfType(
                () -> aspect.checkRole(joinPoint, annotation("adminOnly")), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8004);
        verify(joinPoint, never()).proceed();
    }

    @Test
    @DisplayName("editor 满足 EDITOR 要求")
    void shouldAllowEditorForEditor() throws Throwable {
        TeamContextHolder.set(new TeamContextHolder.TeamContext(1L, 2L, Role.EDITOR));
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        when(joinPoint.proceed()).thenReturn("ok");

        Object result = aspect.checkRole(joinPoint, annotation("editorOnly"));

        assertThat(result).isEqualTo("ok");
    }

    @Test
    @DisplayName("无团队上下文返回 8010")
    void shouldRejectWithoutContext() throws Throwable {
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);

        BusinessException error = catchThrowableOfType(
                () -> aspect.checkRole(joinPoint, annotation("adminOnly")), BusinessException.class);

        assertThat(error.getCode()).isEqualTo(8010);
        verify(joinPoint, never()).proceed();
    }

    private RequireRole annotation(String methodName) throws NoSuchMethodException {
        return Sample.class.getMethod(methodName).getAnnotation(RequireRole.class);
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
}
