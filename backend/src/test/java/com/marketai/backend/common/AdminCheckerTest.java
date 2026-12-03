package com.marketai.backend.common;

import com.marketai.backend.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("管理员身份判断单元测试")
class AdminCheckerTest {

    private AdminChecker adminChecker;

    @BeforeEach
    void setUp() {
        adminChecker = new AdminChecker();
        ReflectionTestUtils.setField(adminChecker, "adminEmails", "a@x.com, b@y.com");
    }

    @Test
    @DisplayName("逗号分隔且带空格的邮箱均可识别为管理员")
    void shouldMatchCommaSeparatedEmailsWithSpaces() {
        assertThat(adminChecker.isAdmin("a@x.com")).isTrue();
        assertThat(adminChecker.isAdmin(" b@y.com ")).isTrue();
        assertThat(adminChecker.isAdmin("b@y.com")).isTrue();
    }

    @Test
    @DisplayName("非列表邮箱、null 与空串均不是管理员")
    void shouldRejectUnknownNullOrBlankEmail() {
        assertThat(adminChecker.isAdmin("c@x.com")).isFalse();
        assertThat(adminChecker.isAdmin((String) null)).isFalse();
        assertThat(adminChecker.isAdmin("")).isFalse();
        assertThat(adminChecker.isAdmin("   ")).isFalse();
    }

    @Test
    @DisplayName("邮箱匹配区分大小写")
    void shouldMatchCaseSensitively() {
        assertThat(adminChecker.isAdmin("A@X.COM")).isFalse();
        assertThat(adminChecker.isAdmin("B@Y.COM")).isFalse();
    }

    @Test
    @DisplayName("用户对象为空或无邮箱时不是管理员")
    void shouldRejectNullOrEmailLessUser() {
        assertThat(adminChecker.isAdmin((User) null)).isFalse();
        assertThat(adminChecker.isAdmin(User.builder().id(1L).build())).isFalse();
        assertThat(adminChecker.isAdmin(User.builder().id(1L).email("a@x.com").build())).isTrue();
    }
}
