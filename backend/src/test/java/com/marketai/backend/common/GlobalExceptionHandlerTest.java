package com.marketai.backend.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 全局异常处理单元测试。
 */
@DisplayName("全局异常处理")
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    @DisplayName("请求体格式错误返回 400 而不是 500")
    void shouldReturnParamErrorWhenBodyNotReadable() {
        HttpMessageNotReadableException exception = new HttpMessageNotReadableException(
                "Cannot read JSON", new MockHttpInputMessage(new byte[0]));

        Result<Void> result = handler.handleNotReadable(exception);

        assertThat(result.getCode()).isEqualTo(400);
        assertThat(result.getMessage()).isEqualTo("请求体格式错误");
    }
}
