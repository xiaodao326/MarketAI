package com.marketai.backend.service.impl;

import com.marketai.backend.config.TeamProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 邀请邮件发送。
 * SMTP 通过标准 SPRING_MAIL_* 环境变量配置; 未配置时只记录日志, 不影响邀请接口返回链接。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InvitationMailService {

    private static final String TEMPLATE_PATH = "templates/email/team-invitation.html";

    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final TeamProperties teamProperties;

    public void sendInvitation(String toEmail, String teamName, String inviterName,
                               String role, String inviteUrl) {
        JavaMailSender mailSender = mailSenderProvider.getIfAvailable();
        // docker compose 会传入空的 SPRING_MAIL_* 变量, 空 host 视为未配置 SMTP
        boolean hostMissing = mailSender instanceof JavaMailSenderImpl impl
                && !StringUtils.hasText(impl.getHost());
        if (mailSender == null || hostMissing) {
            log.info("未配置 SMTP, 跳过邀请邮件: to={}, inviteUrl={}", toEmail, inviteUrl);
            return;
        }
        try {
            MimeMessageHelper helper = new MimeMessageHelper(
                    mailSender.createMimeMessage(), StandardCharsets.UTF_8.name());
            helper.setFrom(teamProperties.getFromAddress());
            helper.setTo(toEmail);
            helper.setSubject("邀请你加入 " + teamName + " 团队");
            helper.setText(render(teamName, inviterName, role, inviteUrl), true);
            mailSender.send(helper.getMimeMessage());
        } catch (Exception e) {
            // 邮件是可选能力, 发送失败不能影响邀请创建结果
            log.warn("邀请邮件发送失败: to={}", toEmail, e);
        }
    }

    private String render(String teamName, String inviterName, String role, String inviteUrl) {
        try (InputStream input = new ClassPathResource(TEMPLATE_PATH).getInputStream()) {
            String template = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            return template
                    .replace("{{teamName}}", HtmlUtils.htmlEscape(teamName))
                    .replace("{{inviterName}}", HtmlUtils.htmlEscape(inviterName))
                    .replace("{{role}}", HtmlUtils.htmlEscape(role))
                    .replace("{{inviteUrl}}", HtmlUtils.htmlEscape(inviteUrl))
                    .replace("{{expiryDays}}", String.valueOf(teamProperties.getInvitationExpiryDays()));
        } catch (IOException e) {
            log.warn("邀请邮件模板读取失败, 使用纯文本兜底", e);
            return "<p>" + HtmlUtils.htmlEscape(inviterName) + " 邀请你加入 "
                    + HtmlUtils.htmlEscape(teamName) + " 团队, 角色: "
                    + HtmlUtils.htmlEscape(role) + "。</p><p><a href=\""
                    + HtmlUtils.htmlEscape(inviteUrl) + "\">接受邀请</a></p>";
        }
    }
}
