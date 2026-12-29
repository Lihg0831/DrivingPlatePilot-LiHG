package com.jiakao.ydt.security.verify;

import com.jiakao.ydt.common.exception.BusinessException;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * 真实 SMTP 邮件通道（支持 QQ 邮箱 SSL 465、163 邮箱及企业 SMTP，§4.3 / AC-S1-06）。
 */
@Slf4j
@Component
public class SmtpEmailVerificationChannel implements VerificationChannel {

    public static final String CHANNEL_TYPE = "SMTP_EMAIL";

    private final JavaMailSender mailSender;
    private final String mailUsername;
    private final String mailPassword;
    private final String mailFrom;

    @Autowired
    public SmtpEmailVerificationChannel(
            ObjectProvider<JavaMailSender> mailSenderProvider,
            @Value("${spring.mail.username:}") String mailUsername,
            @Value("${spring.mail.password:}") String mailPassword,
            @Value("${app.mail.from:${spring.mail.username:}}") String mailFrom) {
        this(mailSenderProvider == null ? null : mailSenderProvider.getIfAvailable(),
                mailUsername, mailPassword, mailFrom);
    }

    public SmtpEmailVerificationChannel(
            JavaMailSender mailSender,
            String mailUsername,
            String mailPassword,
            String mailFrom) {
        this.mailSender = mailSender;
        this.mailUsername = mailUsername == null ? "" : mailUsername.trim();
        this.mailPassword = mailPassword == null ? "" : mailPassword.trim();
        this.mailFrom = mailFrom == null ? "" : mailFrom.trim();
    }

    @Override
    public String channelType() {
        return CHANNEL_TYPE;
    }

    @Override
    public boolean isReady() {
        return mailSender != null && !mailUsername.isEmpty() && !mailPassword.isEmpty();
    }

    @Override
    public void sendCode(VerificationMessage msg) {
        if (!isReady()) {
            throw new IllegalStateException("SMTP 邮件通道尚未配置发信账号或授权码");
        }
        if (msg == null || msg.target() == null || msg.target().isBlank()) {
            throw new BusinessException(400, "收件人邮箱不能为空");
        }
        String fromAddress = !mailFrom.isEmpty() ? mailFrom : mailUsername;
        String subject = (msg.subject() == null || msg.subject().isBlank())
                ? "【驾考直通车】安全验证码"
                : msg.subject();
        try {
            MimeMessage mimeMessage = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mimeMessage, true, StandardCharsets.UTF_8.name());
            helper.setFrom(fromAddress);
            helper.setTo(msg.target().trim());
            helper.setSubject(subject);
            helper.setText(buildHtmlBody(msg), true);
            mailSender.send(mimeMessage);
            log.info("smtp_verification_mail_sent scene={} target={}",
                    msg.scene(), DevLogVerificationChannel.maskEmail(msg.target()));
        } catch (MessagingException | MailException ex) {
            log.warn("smtp_verification_mail_failed scene={} target={} errorType={}",
                    msg.scene(), DevLogVerificationChannel.maskEmail(msg.target()), ex.getClass().getSimpleName());
            throw new BusinessException(500, "邮件发送失败，请稍后重试或检查邮箱服务配置");
        }
    }

    static String buildHtmlBody(VerificationMessage msg) {
        String title = escapeHtml(msg.title() == null || msg.title().isBlank() ? "安全验证通知" : msg.title());
        String bodyText = escapeHtml(msg.bodyText() == null ? "" : msg.bodyText());
        StringBuilder html = new StringBuilder(768);
        html.append("<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"UTF-8\"/></head>")
                .append("<body style=\"margin:0;padding:24px;background:#f8fafc;font-family:'PingFang SC','Microsoft YaHei',sans-serif;color:#1e293b;\">")
                .append("<div style=\"max-width:520px;margin:0 auto;background:#ffffff;border-radius:12px;border:1px solid #e2e8f0;padding:28px;\">")
                .append("<div style=\"font-size:18px;font-weight:700;color:#1d4ed8;margin-bottom:12px;\">驾考直通车 · ").append(title).append("</div>")
                .append("<p style=\"font-size:14px;line-height:1.7;margin:0 0 18px;\">").append(bodyText).append("</p>");
        if (msg.code() != null && !msg.code().isBlank()) {
            html.append("<div style=\"text-align:center;padding:16px 12px;background:#eff6ff;border:1px dashed #93c5fd;border-radius:10px;margin-bottom:18px;\">")
                    .append("<span style=\"font-size:28px;font-weight:700;letter-spacing:8px;color:#1e3a8a;\">")
                    .append(escapeHtml(msg.code()))
                    .append("</span></div>")
                    .append("<p style=\"font-size:13px;color:#475569;margin:0 0 8px;\">验证码有效期 <strong>")
                    .append(Math.max(1, msg.expireMinutes()))
                    .append(" 分钟</strong>，仅限本次操作使用。</p>")
                    .append("<p style=\"font-size:12px;color:#64748b;margin:0;\">安全防钓鱼提示：驾考直通车官方人员绝不会向您索要验证码，请勿转发或泄露给他人。如非本人操作，请忽略此邮件。</p>");
        } else {
            html.append("<p style=\"font-size:12px;color:#64748b;margin:0;\">此邮件由驾考直通车系统自动发送，请勿直接回复。</p>");
        }
        html.append("</div></body></html>");
        return html.toString();
    }

    private static String escapeHtml(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
