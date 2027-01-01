package com.jiakao.ydt.extnotify.channel;

import com.jiakao.ydt.extnotify.spi.ExternalNotifyChannel;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyMessage;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyResult;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyStatus;
import com.jiakao.ydt.security.verify.DevLogVerificationChannel;
import com.jiakao.ydt.security.verify.SmtpEmailVerificationChannel;
import com.jiakao.ydt.security.verify.VerificationMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * 站外邮件提醒通道（复用包 1 {@link SmtpEmailVerificationChannel} / {@code JavaMailSender}）。
 */
@Slf4j
@Component
public class EmailExternalNotifyChannel implements ExternalNotifyChannel {

    public static final String CHANNEL_TYPE = "EMAIL";
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final SmtpEmailVerificationChannel smtpEmailChannel;

    @Autowired
    public EmailExternalNotifyChannel(SmtpEmailVerificationChannel smtpEmailChannel) {
        this.smtpEmailChannel = smtpEmailChannel;
    }

    @Override
    public String channelType() {
        return CHANNEL_TYPE;
    }

    @Override
    public boolean isReady() {
        return smtpEmailChannel != null && smtpEmailChannel.isReady();
    }

    @Override
    public ExternalNotifyResult send(ExternalNotifyMessage message) {
        Objects.requireNonNull(message, "message must not be null");
        String targetMasked = DevLogVerificationChannel.maskEmail(message.target());
        if (message.target() == null || message.target().isBlank()) {
            return new ExternalNotifyResult(CHANNEL_TYPE, ExternalNotifyStatus.FAILED, targetMasked, "收件邮箱为空");
        }
        if (!isReady()) {
            return new ExternalNotifyResult(CHANNEL_TYPE, ExternalNotifyStatus.FAILED, targetMasked, "SMTP 邮件服务尚未配置");
        }
        String title = nonBlankOr(message.title(), "日程提醒");
        StringBuilder body = new StringBuilder();
        body.append(nonBlankOr(message.content(), "您有一条待办驾考日程提醒"));
        if (message.targetTime() != null) {
            body.append("（日程时间：").append(message.targetTime().format(TIME_FMT)).append(" Asia/Shanghai）");
        }
        String subject = "【驾考直通车】" + title;
        try {
            smtpEmailChannel.sendCode(VerificationMessage.notification(
                    message.target().trim(),
                    nonBlankOr(message.reminderType(), "EXTERNAL_REMINDER"),
                    subject,
                    title,
                    body.toString()));
            return new ExternalNotifyResult(CHANNEL_TYPE, ExternalNotifyStatus.SENT, targetMasked, "邮件发送成功");
        } catch (RuntimeException ex) {
            log.warn("external_email_send_failed userId={} reminderType={} target={} errorType={}",
                    message.userId(), message.reminderType(), targetMasked, ex.getClass().getSimpleName());
            return new ExternalNotifyResult(
                    CHANNEL_TYPE,
                    ExternalNotifyStatus.FAILED,
                    targetMasked,
                    truncateMessage(ex.getMessage(), "邮件发送失败"));
        }
    }

    private static String nonBlankOr(String val, String fallback) {
        return val == null || val.isBlank() ? fallback : val.trim();
    }

    private static String truncateMessage(String msg, String fallback) {
        if (msg == null || msg.isBlank()) {
            return fallback;
        }
        String clean = msg.trim();
        return clean.length() <= 200 ? clean : clean.substring(0, 200);
    }
}
