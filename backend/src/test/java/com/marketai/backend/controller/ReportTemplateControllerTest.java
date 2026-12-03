package com.marketai.backend.controller;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.dto.report.CreateReportTemplateRequest;
import com.marketai.backend.entity.User;
import com.marketai.backend.service.ReportTemplateService;
import com.marketai.backend.common.AdminChecker;
import com.marketai.backend.vo.report.ReportTemplateVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 报告模板控制器单元测试：直接调用方法，不启动 MockMvc。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("报告模板控制器")
class ReportTemplateControllerTest {

    @Mock
    private ReportTemplateService service;

    @Mock
    private AdminChecker adminChecker;

    @InjectMocks
    private ReportTemplateController controller;

    private final CreateReportTemplateRequest req = new CreateReportTemplateRequest();

    private final ReportTemplateVO vo = ReportTemplateVO.builder()
            .id(1L)
            .code("custom_template")
            .name("自定义模板")
            .build();

    @Test
    @DisplayName("非管理员写模板返回 403 且不调用服务")
    void shouldRejectNonAdminTemplateWrite() {
        User user = User.builder().id(1L).email("user@example.com").build();
        when(adminChecker.isAdmin(user)).thenReturn(false);

        assertThatThrownBy(() -> controller.create(user, req))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 403);

        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("管理员可以创建模板")
    void shouldAllowAdminTemplateWrite() {
        User user = User.builder().id(1L).email("admin@example.com").build();
        when(adminChecker.isAdmin(user)).thenReturn(true);
        when(service.createTemplate(req)).thenReturn(vo);

        controller.create(user, req);

        verify(service).createTemplate(req);
    }

    @Test
    @DisplayName("匿名读取返回 401")
    void shouldRejectAnonymousRead() {
        assertThatThrownBy(() -> controller.list(null))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 401);
    }
}
