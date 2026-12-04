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
    @DisplayName("伪造的 X-Forwarded-For 首值被忽略，使用代理追加的最后一跳")
    void shouldIgnoreSpoofedFirstForwardedForValue() {
        MockHttpServletRequest request = request("10.0.0.1", UA, REFERER);
        // 攻击者伪造首值，真实客户端地址由可信代理追加在末尾
        request.addHeader("X-Forwarded-For", "1.1.1.1, 203.0.113.9");
        when(shareService.renderPublic(TOKEN, null, "203.0.113.9", UA, REFERER))
                .thenReturn(ShareRenderVO.builder().id(1L).build());

        controller.view(TOKEN, null, request);

        org.mockito.Mockito.verify(shareService)
                .renderPublic(TOKEN, null, "203.0.113.9", UA, REFERER);
    }

    @Test
    @DisplayName("X-Real-IP 优先于 X-Forwarded-For")
    void shouldPreferRealIpHeader() {
        MockHttpServletRequest request = request("10.0.0.1", UA, REFERER);
        request.addHeader("X-Real-IP", "198.51.100.5");
        request.addHeader("X-Forwarded-For", "1.1.1.1, 203.0.113.9");
        when(shareService.renderPublic(TOKEN, null, "198.51.100.5", UA, REFERER))
                .thenReturn(ShareRenderVO.builder().id(1L).build());

        controller.view(TOKEN, null, request);

        org.mockito.Mockito.verify(shareService)
                .renderPublic(TOKEN, null, "198.51.100.5", UA, REFERER);
    }

    @Test
    @DisplayName("无 X-Real-IP 时取 X-Forwarded-For 最后一个非空跳")
    void shouldUseLastForwardedForHop() {
        MockHttpServletRequest request = request("10.0.0.1", UA, REFERER);
        request.addHeader("X-Forwarded-For", "1.1.1.1, 10.0.0.1, 203.0.113.9");
        when(shareService.renderPublic(TOKEN, null, "203.0.113.9", UA, REFERER))
                .thenReturn(ShareRenderVO.builder().id(1L).build());

        controller.view(TOKEN, null, request);

        org.mockito.Mockito.verify(shareService)
                .renderPublic(TOKEN, null, "203.0.113.9", UA, REFERER);
    }

    @Test
    @DisplayName("解析出的 IP 截断到 45 字符")
    void shouldTruncateLongIp() {
        String longIp = "1".repeat(60);
        MockHttpServletRequest request = request("10.0.0.1", UA, REFERER);
        request.addHeader("X-Real-IP", longIp);
        when(shareService.renderPublic(TOKEN, null, "1".repeat(45), UA, REFERER))
                .thenReturn(ShareRenderVO.builder().id(1L).build());

        controller.view(TOKEN, null, request);

        org.mockito.Mockito.verify(shareService)
                .renderPublic(TOKEN, null, "1".repeat(45), UA, REFERER);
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
