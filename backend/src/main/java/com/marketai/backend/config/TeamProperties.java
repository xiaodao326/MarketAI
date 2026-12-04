package com.marketai.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 团队协作配置 — 绑定 application.yml 中的 marketai.team 节点。
 * 默认值保证不配置 application.yml 时也能正常运行。
 */
@Component
@ConfigurationProperties(prefix = "marketai.team")
public class TeamProperties {

    /** 邀请链接前端基础地址, 实际链接为 {inviteBaseUrl}?token=... */
    private String inviteBaseUrl = "http://localhost:5173/invitation/accept";

    /** 邀请有效期(天) */
    private int invitationExpiryDays = 7;

    /** 邀请邮件发件人地址 (无 SMTP 时不发送, 仅记录日志) */
    private String fromAddress = "noreply@marketai.local";

    public String getInviteBaseUrl() {
        return inviteBaseUrl;
    }

    public void setInviteBaseUrl(String inviteBaseUrl) {
        this.inviteBaseUrl = inviteBaseUrl;
    }

    public int getInvitationExpiryDays() {
        return invitationExpiryDays;
    }

    public void setInvitationExpiryDays(int invitationExpiryDays) {
        this.invitationExpiryDays = invitationExpiryDays;
    }

    public String getFromAddress() {
        return fromAddress;
    }

    public void setFromAddress(String fromAddress) {
        this.fromAddress = fromAddress;
    }
}
