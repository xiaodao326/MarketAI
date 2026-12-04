package com.marketai.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 报告分享配置 — 绑定 application.yml 中的 marketai.share 节点。
 */
@Component
@ConfigurationProperties(prefix = "marketai.share")
public class ShareLinkProperties {

    /** 分享链接前端基础地址。 */
    private String baseUrl = "http://localhost:5173";

    /** 密码校验窗口内最大尝试次数。 */
    private int passwordMaxAttempts = 10;

    /** 密码校验窗口时长（分钟）。 */
    private int passwordWindowMinutes = 15;

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public int getPasswordMaxAttempts() {
        return passwordMaxAttempts;
    }

    public void setPasswordMaxAttempts(int passwordMaxAttempts) {
        this.passwordMaxAttempts = passwordMaxAttempts;
    }

    public int getPasswordWindowMinutes() {
        return passwordWindowMinutes;
    }

    public void setPasswordWindowMinutes(int passwordWindowMinutes) {
        this.passwordWindowMinutes = passwordWindowMinutes;
    }
}
