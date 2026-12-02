package com.marketai.backend.ai.datasource.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("HttpUtils 单元测试")
class HttpUtilsTest {

    private MockWebServer server;
    private HttpUtils httpUtils;

    @BeforeEach
    void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
        httpUtils = new HttpUtils(new ObjectMapper());
    }

    @AfterEach
    void tearDown() throws IOException {
        server.shutdown();
    }

    @Test
    @DisplayName("200: 返回响应体并携带默认浏览器 UA")
    void shouldReturnBodyWithDefaultUserAgent() throws InterruptedException {
        server.enqueue(new MockResponse().setResponseCode(200).setBody("hello"));

        String body = httpUtils.get(server.url("/ok").toString(), Map.of());

        assertThat(body).isEqualTo("hello");
        RecordedRequest request = server.takeRequest();
        assertThat(request.getHeader("User-Agent")).contains("Mozilla/5.0").contains("Chrome");
    }

    @Test
    @DisplayName("自定义请求头覆盖默认 UA")
    void shouldOverrideDefaultHeaders() throws InterruptedException {
        server.enqueue(new MockResponse().setResponseCode(200).setBody("custom"));

        httpUtils.get(server.url("/custom").toString(), Map.of("User-Agent", "MarketAI-Test"));

        assertThat(server.takeRequest().getHeader("User-Agent")).isEqualTo("MarketAI-Test");
    }

    @Test
    @DisplayName("500 后重试成功")
    void shouldRetryAfter500() {
        server.enqueue(new MockResponse().setResponseCode(500).setBody("boom"));
        server.enqueue(new MockResponse().setResponseCode(200).setBody("recovered"));

        String body = httpUtils.get(server.url("/retry").toString(), Map.of());

        assertThat(body).isEqualTo("recovered");
        assertThat(server.getRequestCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("429 读取 Retry-After 后重试成功")
    void shouldRetryAfter429WithRetryAfterHeader() {
        server.enqueue(new MockResponse()
                .setResponseCode(429)
                .setHeader("Retry-After", "1")
                .setBody("slow down"));
        server.enqueue(new MockResponse().setResponseCode(200).setBody("ok-after-429"));

        String body = httpUtils.get(server.url("/limited").toString(), Map.of());

        assertThat(body).isEqualTo("ok-after-429");
        assertThat(server.getRequestCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("404 直接抛异常且不重试")
    void shouldNotRetryOn404() {
        server.enqueue(new MockResponse().setResponseCode(404).setBody("not found"));

        assertThatThrownBy(() -> httpUtils.get(server.url("/missing").toString(), Map.of()))
                .isInstanceOf(DataSourceHttpException.class)
                .hasMessageContaining("404");

        assertThat(server.getRequestCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("getJson 解析 JSON 响应")
    void shouldParseJson() {
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"word\":\"AI\",\"num\":123}"));

        JsonNode json = httpUtils.getJson(server.url("/json").toString(), Map.of());

        assertThat(json.path("word").asText()).isEqualTo("AI");
        assertThat(json.path("num").asInt()).isEqualTo(123);
    }

    @Test
    @DisplayName("getXml 原样返回 XML 文本")
    void shouldReturnXmlText() {
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/xml")
                .setBody("<feed><entry>1</entry></feed>"));

        String xml = httpUtils.getXml(server.url("/xml").toString(), Map.of());

        assertThat(xml).isEqualTo("<feed><entry>1</entry></feed>");
    }
}
