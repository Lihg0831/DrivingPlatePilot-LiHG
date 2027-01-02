package com.jiakao.ydt.sms.channel;

import com.jiakao.ydt.extnotify.spi.ExternalNotifyChannel;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyMessage;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyResult;
import com.jiakao.ydt.extnotify.spi.ExternalNotifyStatus;
import com.jiakao.ydt.security.verify.DevLogVerificationChannel;
import com.jiakao.ydt.security.verify.VerificationSendResult;
import com.jiakao.ydt.sms.service.SmsOtpService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Objects;

/**
 * 站外短信提醒通道实现（FEAT-01，实现 {@link ExternalNotifyChannel} SPI）：
 * 依赖单向指向 {@code extnotify.spi}，杜绝领域包循环依赖。
 */
@Slf4j
@Component
public class SmsExternalNotifyChannel implements ExternalNotifyChannel {

    public static final String CHANNEL_TYPE = "SMS";

    private final SmsOtpService smsOtpService;

    @Autowired
    public SmsExternalNotifyChannel(SmsOtpService smsOtpService) {
        this.smsOtpService = Objects.requireNonNull(smsOtpService, "smsOtpService");
    }

    @Override
    public String channelType() {
        return CHANNEL_TYPE;
    }

    @Override
    public boolean isReady() {
        return smsOtpService.isRealProviderReady();
    }

    @Override
    public ExternalNotifyResult send(ExternalNotifyMessage message) {
        Objects.requireNonNull(message, "message must not be null");
        String targetMasked = DevLogVerificationChannel.maskPhone(message.target());
        if (message.target() == null || message.target().isBlank()) {
            return new ExternalNotifyResult(CHANNEL_TYPE, ExternalNotifyStatus.FAILED, targetMasked, "接收手机号为空");
        }
        String bizType = mapReminderTypeToBizType(message.reminderType());
        try {
            VerificationSendResult res = smsOtpService.sendNotificationSms(
                    bizType,
                    message.target().trim(),
                    message.title(),
                    message.content());
            if (res.degraded()) {
                return new ExternalNotifyResult(
                        CHANNEL_TYPE,
                        ExternalNotifyStatus.DEGRADED_DEV_LOG,
                        targetMasked,
                        res.message());
            }
            if (res.errorCode() != null) {
                return new ExternalNotifyResult(
                        CHANNEL_TYPE,
                        ExternalNotifyStatus.FAILED,
                        targetMasked,
                        res.message());
            }
            return new ExternalNotifyResult(CHANNEL_TYPE, ExternalNotifyStatus.SENT, targetMasked, "短信发送成功");
        } catch (RuntimeException ex) {
            log.warn("external_sms_send_failed userId={} reminderType={} target={} errorType={}",
                    message.userId(), message.reminderType(), targetMasked, ex.getClass().getSimpleName());
            return new ExternalNotifyResult(
                    CHANNEL_TYPE,
                    ExternalNotifyStatus.FAILED,
                    targetMasked,
                    ex.getMessage() == null || ex.getMessage().isBlank() ? "短信发送失败" : ex.getMessage());
        }
    }

    private static String mapReminderTypeToBizType(String reminderType) {
        if (reminderType == null || reminderType.isBlank()) {
            return "TEST";
        }
        return switch (reminderType.trim().toUpperCase(Locale.ROOT)) {
            case "EXAM_24H" -> "NOTIFY_EXAM_24H";
            case "APPT_2H" -> "NOTIFY_APPT_2H";
            case "APPOINTMENT_CONFIRMED" -> "NOTIFY_BOOKING";
            case "ENROLLMENT_SUCCESS" -> "NOTIFY_ENROLLMENT";
            default -> "TEST";
        };
    }
}
