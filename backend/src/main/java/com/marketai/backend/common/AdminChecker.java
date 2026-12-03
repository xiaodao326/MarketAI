package com.marketai.backend.common;

import com.marketai.backend.entity.User;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * 管理员身份判断组件。
 *
 * <p>统一解析 {@code marketai.admin.emails} 配置：逗号分隔、逐项 trim、区分大小写，
 * 供 Controller、认证服务与 WebSocket 拦截器复用，避免各处重复实现。</p>
 */
@Component
public class AdminChecker {

    @Value("${marketai.admin.emails:demo@marketai.com}")
    private String adminEmails;

    /**
     * 判断邮箱是否属于管理员列表。
     */
    public boolean isAdmin(String email) {
        if (email == null || email.isBlank() || adminEmails == null || adminEmails.isBlank()) {
            return false;
        }
        String normalized = email.trim();
        return Arrays.stream(adminEmails.split(","))
                .map(String::trim)
                .anyMatch(normalized::equals);
    }

    /**
     * 判断用户是否为管理员；用户为空或缺少邮箱时返回 false。
     */
    public boolean isAdmin(User user) {
        return user != null && isAdmin(user.getEmail());
    }
}
