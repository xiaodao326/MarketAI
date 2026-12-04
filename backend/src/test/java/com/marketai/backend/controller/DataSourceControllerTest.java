package com.marketai.backend.controller;

import com.marketai.backend.ai.datasource.CollectorService;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.common.Role;
import com.marketai.backend.entity.Project;
import com.marketai.backend.entity.User;
import com.marketai.backend.security.RequireRole;
import com.marketai.backend.security.TeamAccessService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 手动采集接口的团队权限单元测试。
 */
@DisplayName("数据采集接口团队权限")
@ExtendWith(MockitoExtension.class)
class DataSourceControllerTest {

    private static final Long PROJECT_ID = 100L;

    @Mock
    private CollectorService collectorService;

    @Mock
    private TeamAccessService teamAccessService;

    private DataSourceController controller;
    private User user;

    @BeforeEach
    void setUp() {
        controller = new DataSourceController(collectorService, List.of(), teamAccessService);
        user = User.builder().id(1L).build();
    }

    @Test
    @DisplayName("手动采集声明 editor 团队角色")
    void shouldDeclareEditorRole() throws NoSuchMethodException {
        RequireRole annotation = DataSourceController.class
                .getMethod("triggerCollect", Long.class, User.class)
                .getAnnotation(RequireRole.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.value()).isEqualTo(Role.EDITOR);
    }

    @Test
    @DisplayName("无团队上下文时拒绝采集")
    void shouldRejectCollectWithoutTeam() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_REQUIRED));

        assertThatThrownBy(() -> controller.triggerCollect(PROJECT_ID, user))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(8010);
        verify(collectorService, never()).collectForProject(PROJECT_ID);
    }

    @Test
    @DisplayName("角色不足时拒绝采集")
    void shouldRejectCollectWhenRoleInsufficient() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenThrow(new BusinessException(ResultCode.TEAM_ROLE_FORBIDDEN));

        assertThatThrownBy(() -> controller.triggerCollect(PROJECT_ID, user))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(8004);
        verify(collectorService, never()).collectForProject(PROJECT_ID);
    }

    @Test
    @DisplayName("通过团队校验后触发采集")
    void shouldTriggerCollectAfterTeamCheck() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.EDITOR))
                .thenReturn(Project.builder().id(PROJECT_ID).teamId(5L).build());

        controller.triggerCollect(PROJECT_ID, user);

        verify(teamAccessService).requireProject(PROJECT_ID, Role.EDITOR);
    }
}
