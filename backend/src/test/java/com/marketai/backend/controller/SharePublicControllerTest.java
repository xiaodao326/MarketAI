package com.marketai.backend.controller;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.Result;
import com.marketai.backend.common.ResultCode;
import com.marketai.backend.service.export.ShareLinkService;
import com.marketai.backend.vo.export.ShareRenderVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * 公开分享控制器单元测试：直接调用控制器方法，不启动 MockMvc。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("公开分享控制器")
class SharePublicControllerTest {

    private static final String TOKEN = "share-token";
    private static final String IP = "203.0.113.7";
    private static final String UA = "Mozilla/5.0";
    private static final String REFERER = "https://ref.example.com";

    @Mock
    private ShareLinkService shareService;

    @InjectMocks
    private SharePublicController controller;

    @Test
    @DisplayName("无密码分享成功返回渲染数据与 no-store 响应头")
    void shouldReturnRenderedShareWithoutPassword() {
        ShareRenderVO vo = ShareRenderVO.builder().id(1L).title("报告").permission("view").build();
        when(shareService.renderPublic(TOKEN, null, IP, UA, REFERER)).thenReturn(vo);

        ResponseEntity<Result<ShareRenderVO>> response =
                controller.view(TOKEN, null, request(IP, UA, REFERER));

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isZero();
        assertThat(response.getBody().getData()).isSameAs(vo);
        assertThat(response.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
    }

    @Test
    @DisplayName("IP 优先取 X-Forwarded-For 首个值")
    void shouldUseFirstForwardedForIp() {
        MockHttpServletRequest request = request("10.0.0.1", UA, REFERER);
        request.addHeader("X-Forwarded-For", "203.0.113.9, 10.0.0.1");
        when(shareService.renderPublic(TOKEN, null, "203.0.113.9", UA, REFERER))
                .thenReturn(ShareRenderVO.builder().id(1L).build());

        controller.view(TOKEN, null, request);

        // Mockito 校验调用参数；若不匹配则返回 null 导致断言失败
        org.mockito.Mockito.verify(shareService)
                .renderPublic(TOKEN, null, "203.0.113.9", UA, REFERER);
    }

    @Test
    @DisplayName("7008 / 7009 / 7010 业务错误透传")
    void shouldPropagateShareErrors() {
        when(shareService.renderPublic(TOKEN, null, IP, UA, REFERER))
                .thenThrow(new BusinessException(ResultCode.SHARE_NOT_FOUND));
        assertThatThrownBy(() -> controller.view(TOKEN, null, request(IP, UA, REFERER)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7008);

        when(shareService.renderPublic(TOKEN, "pwd", IP, UA, REFERER))
                .thenThrow(new BusinessException(ResultCode.SHARE_PASSWORD_REQUIRED));
        assertThatThrownBy(() -> controller.view(TOKEN, "pwd", request(IP, UA, REFERER)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7009);

        when(shareService.renderPublic(TOKEN, "bad", IP, UA, REFERER))
                .thenThrow(new BusinessException(ResultCode.SHARE_PASSWORD_INVALID));
        assertThatThrownBy(() -> controller.view(TOKEN, "bad", request(IP, UA, REFERER)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", 7010);
    }

    @Test
    @DisplayName("ShareRenderVO 不包含用户、token 或密码字段")
    void shouldNotExposeSensitiveFields() {
        Set<String> fields = Arrays.stream(ShareRenderVO.class.getDeclaredFields())
                .map(Field::getName)
                .collect(Collectors.toSet());

        assertThat(fields)
                .doesNotContain("userId", "shareToken", "sharePassword", "hasSharePassword");
    }

    private MockHttpServletRequest request(String ip, String ua, String referer) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(ip);
        if (ua != null) {
            request.addHeader(HttpHeaders.USER_AGENT, ua);
        }
        if (referer != null) {
            request.addHeader(HttpHeaders.REFERER, referer);
        }
        return request;
    }
}
