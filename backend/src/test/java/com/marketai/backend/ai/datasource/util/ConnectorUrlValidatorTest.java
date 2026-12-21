package com.marketai.backend.ai.datasource.util;

import com.marketai.backend.common.BusinessException;
import com.marketai.backend.common.ResultCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("数据源出站 URL 白名单校验器（防 SSRF）")
class ConnectorUrlValidatorTest {

    @Test
    @DisplayName("允许各数据源白名单内的官方 HTTPS 地址")
    void shouldAllowWhitelistedHttpsUrls() {
        assertThat(ConnectorUrlValidator.requireSafeUrl("google_trends", "https://serpapi.com/search.json"))
                .isEqualTo("https://serpapi.com/search.json");
        assertThat(ConnectorUrlValidator.requireSafeUrl("google_trends", "https://trends.google.com/trending/rss"))
                .isEqualTo("https://trends.google.com/trending/rss");
        assertThat(ConnectorUrlValidator.requireSafeUrl("reddit", "https://arctic-shift.photon-reddit.com"))
                .isEqualTo("https://arctic-shift.photon-reddit.com");
        assertThat(ConnectorUrlValidator.requireSafeUrl("twitter", "https://api.x.com/2"))
                .isEqualTo("https://api.x.com/2");
        assertThat(ConnectorUrlValidator.requireSafeUrl("g2", "https://data.g2.com/api/v1"))
                .isEqualTo("https://data.g2.com/api/v1");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://api.twitter.com/2",
            "http://127.0.0.1:8080/internal",
            "https://127.0.0.1/admin",
            "http://169.254.169.254/latest/meta-data/",
            "https://169.254.169.254/latest/meta-data/",
            "https://[::1]/secret",
            "https://localhost/secret",
            "https://metadata.google.internal/computeMetadata/v1/",
            "https://api.twitter.com@evil.com/2",
            "https://evil.com/api.twitter.com",
            "https://fakeapi.twitter.com/2",
            "file:///etc/passwd",
            "https://serpapi.com/search.json"
    })
    @DisplayName("拒绝非 HTTPS、内网/IP、userinfo 伪装与跨源域名")
    void shouldRejectUnsafeUrlsForTwitter(String unsafeUrl) {
        assertThatThrownBy(() -> ConnectorUrlValidator.requireSafeUrl("twitter", unsafeUrl))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("validateConfigUrls 校验所有 *_url 配置并放行非 URL 与空值")
    void shouldValidateAllUrlKeysInConfigMap() {
        ConnectorUrlValidator.validateConfigUrls("google_trends", Map.of(
                "serpapi_url", "https://serpapi.com/search.json",
                "geo", "US",
                "rss_url", ""
        ));

        assertThatThrownBy(() -> ConnectorUrlValidator.validateConfigUrls("google_trends", Map.of(
                "serpapi_url", "http://169.254.169.254/latest/meta-data/"
        )))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.DATASOURCE_CONFIG_INVALID.getCode());
    }
}
