package com.marketai.backend.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.dto.report.CreateReportRequest;
import com.marketai.backend.entity.User;
import com.marketai.backend.service.ReportService;
import com.marketai.backend.vo.report.ReportSummaryVO;
import com.marketai.backend.vo.report.ReportVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 报告控制器单元测试：直接调用方法，不启动 MockMvc。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("报告控制器")
class ReportControllerTest {

    @Mock
    private ReportService service;

    @InjectMocks
    private ReportController controller;

    @Test
    @DisplayName("匿名创建返回 401 且不调用服务")
    void shouldRejectAnonymousCreate() {
        assertThatThrownBy(() -> controller.create(null, new CreateReportRequest()))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 401);
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("创建时以当前用户 ID 调用服务")
    void shouldDelegateCreateWithCurrentUser() {
        User user = User.builder().id(7L).email("u@example.com").build();
        CreateReportRequest req = new CreateReportRequest();
        ReportVO vo = ReportVO.builder().id(1L).build();
        when(service.create(7L, req)).thenReturn(vo);

        assertThat(controller.create(user, req).getData()).isSameAs(vo);
        verify(service).create(7L, req);
    }

    @Test
    @DisplayName("删除即归档")
    void shouldDelegateArchive() {
        User user = User.builder().id(7L).email("u@example.com").build();

        controller.delete(user, 1L);

        verify(service).archive(7L, 1L);
    }

    @Test
    @DisplayName("分页结果映射为列表响应")
    void shouldMapPageToListResponse() {
        User user = User.builder().id(7L).email("u@example.com").build();
        ReportSummaryVO summary = ReportSummaryVO.builder().id(1L).title("报告").build();
        Page<ReportSummaryVO> result = new Page<>(2, 12);
        result.setRecords(List.of(summary));
        result.setTotal(30);
        when(service.list(7L, 2, 12, null, null, null, null)).thenReturn(result);

        Map<String, Object> data = controller.list(user, 2, 12, null, null, null, null).getData();

        assertThat(data).containsEntry("records", List.of(summary));
        assertThat(data).containsEntry("total", 30L);
        assertThat(data).containsEntry("page", 2L);
        assertThat(data).containsEntry("size", 12L);
        assertThat(data).containsEntry("pages", 3L);
    }
}
