package com.marketai.backend.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketai.backend.common.BusinessException;
import com.marketai.backend.dto.report.CreateReportTemplateRequest;
import com.marketai.backend.dto.report.ReportBlock;
import com.marketai.backend.dto.report.UpdateReportTemplateRequest;
import com.marketai.backend.entity.ReportTemplate;
import com.marketai.backend.mapper.ReportMapper;
import com.marketai.backend.mapper.ReportTemplateMapper;
import com.marketai.backend.service.report.ReportBlockValidator;
import com.marketai.backend.vo.report.ReportTemplateVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 报告模板服务单元测试。
 * <p>
 * Mapper 全部 Mock，校验器使用真实实现；不启动 Spring 上下文、不访问数据库。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("报告模板服务")
class ReportTemplateServiceImplTest {

    @Mock
    private ReportTemplateMapper templateMapper;

    @Mock
    private ReportMapper reportMapper;

    @Spy
    private ReportBlockValidator validator = new ReportBlockValidator(new ObjectMapper());

    @InjectMocks
    private ReportTemplateServiceImpl service;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "baseMapper", templateMapper);
    }

    @Test
    @DisplayName("编码重复返回 7004 且不插入")
    void shouldRejectDuplicateCode() {
        when(templateMapper.selectCount(any())).thenReturn(1L);
        CreateReportTemplateRequest req = createRequest("full_analysis");

        assertThatThrownBy(() -> service.createTemplate(req))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7004);

        verify(templateMapper, never()).insert(any());
    }

    @Test
    @DisplayName("创建自定义模板，pageCount 缺省 1、isPremium 缺省 false")
    void shouldCreateCustomTemplate() {
        when(templateMapper.selectCount(any())).thenReturn(0L);
        when(templateMapper.insert(any(ReportTemplate.class))).thenReturn(1);
        CreateReportTemplateRequest req = createRequest("my_template");
        req.setPageCount(null);
        req.setIsPremium(null);

        ReportTemplateVO result = service.createTemplate(req);

        assertThat(result.getCode()).isEqualTo("my_template");
        assertThat(result.getName()).isEqualTo("模板-my_template");
        assertThat(result.getPageCount()).isEqualTo(1);
        assertThat(result.getIsPremium()).isFalse();
        assertThat(result.getDefaultBlocks()).hasSize(1);
        verify(templateMapper).insert(any(ReportTemplate.class));
    }

    @Test
    @DisplayName("默认内容块非法返回 7007 且不插入")
    void shouldRejectInvalidDefaultBlocks() {
        when(templateMapper.selectCount(any())).thenReturn(0L);
        CreateReportTemplateRequest req = createRequest("bad_template");
        req.setDefaultBlocks(List.of(
                ReportBlock.builder().id("b1").type("cover").order(0).build(),
                ReportBlock.builder().id("b1").type("table").order(1).build()));

        assertThatThrownBy(() -> service.createTemplate(req))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7007);

        verify(templateMapper, never()).insert(any());
    }

    @Test
    @DisplayName("模板不存在返回 7003")
    void shouldRejectMissingTemplateOnGet() {
        when(templateMapper.selectById(99L)).thenReturn(null);

        assertThatThrownBy(() -> service.getTemplate(99L))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7003);
    }

    @Test
    @DisplayName("更新模板不修改 code")
    void shouldUpdateWithoutChangingCode() {
        ReportTemplate existing = template(1L, "custom_template");
        when(templateMapper.selectById(1L)).thenReturn(existing);
        when(templateMapper.updateById(any(ReportTemplate.class))).thenReturn(1);

        UpdateReportTemplateRequest req = new UpdateReportTemplateRequest();
        req.setName("新名称");
        req.setDescription("新描述");

        ReportTemplateVO result = service.updateTemplate(1L, req);

        ArgumentCaptor<ReportTemplate> captor = ArgumentCaptor.forClass(ReportTemplate.class);
        verify(templateMapper).updateById(captor.capture());
        assertThat(captor.getValue().getCode()).isEqualTo("custom_template");
        assertThat(result.getCode()).isEqualTo("custom_template");
        assertThat(result.getName()).isEqualTo("新名称");
    }

    @Test
    @DisplayName("删除内置模板返回 7005")
    void shouldRejectDeletingBuiltinTemplate() {
        when(templateMapper.selectById(1L)).thenReturn(template(1L, "full_analysis"));

        assertThatThrownBy(() -> service.deleteTemplate(1L))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7005);

        verify(templateMapper, never()).deleteById(anyLong());
    }

    @Test
    @DisplayName("删除被报告引用的模板返回 7006")
    void shouldRejectDeletingTemplateInUse() {
        when(templateMapper.selectById(2L)).thenReturn(template(2L, "weekly_digest"));
        when(reportMapper.selectCount(any())).thenReturn(1L);

        assertThatThrownBy(() -> service.deleteTemplate(2L))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7006);

        verify(templateMapper, never()).deleteById(anyLong());
    }

    @Test
    @DisplayName("删除未被引用的自定义模板")
    void shouldDeleteUnusedCustomTemplate() {
        when(templateMapper.selectById(2L)).thenReturn(template(2L, "weekly_digest"));
        when(reportMapper.selectCount(any())).thenReturn(0L);
        when(templateMapper.deleteById(2L)).thenReturn(1);

        service.deleteTemplate(2L);

        verify(templateMapper).deleteById(2L);
    }

    private CreateReportTemplateRequest createRequest(String code) {
        CreateReportTemplateRequest request = new CreateReportTemplateRequest();
        request.setCode(code);
        request.setName("模板-" + code);
        request.setDefaultBlocks(List.of(
                ReportBlock.builder().id("b1").type("cover").order(0).build()));
        return request;
    }

    private ReportTemplate template(Long id, String code) {
        return ReportTemplate.builder()
                .id(id)
                .code(code)
                .name("模板")
                .pageCount(1)
                .defaultBlocks("[]")
                .isPremium(false)
                .build();
    }
}
