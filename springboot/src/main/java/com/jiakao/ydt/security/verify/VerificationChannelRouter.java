package com.jiakao.ydt.security.verify;

import com.jiakao.ydt.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 验证码与安全通知通道路由器（§4.3）：
 * 优先选择已就绪的 {@link SmtpEmailVerificationChannel}；未配置 SMTP 时，
 * 若 {@code app.mail.allow-dev-fallback=true} 自动路由至 {@link DevLogVerificationChannel}，
 * 否则拒绝发送并返回明确错误。
 */
@Slf4j
@Component
public class VerificationChannelRouter {

    private final SmtpEmailVerificationChannel smtpEmailChannel;
    private final DevLogVerificationChannel devLogChannel;
    private final boolean allowDevFallback;

    @Autowired
    public VerificationChannelRouter(
            SmtpEmailVerificationChannel smtpEmailChannel,
            DevLogVerificationChannel devLogChannel,
            @Value("${app.mail.allow-dev-fallback:true}") boolean allowDevFallback) {
        this.smtpEmailChannel = smtpEmailChannel;
        this.devLogChannel = devLogChannel;
        this.allowDevFallback = allowDevFallback;
    }

    public VerificationChannel resolveEmailChannel() {
        if (smtpEmailChannel != null && smtpEmailChannel.isReady()) {
            return smtpEmailChannel;
        }
        if (allowDevFallback && devLogChannel != null) {
            return devLogChannel;
        }
        throw new BusinessException(500, "邮件验证码服务未配置，请联系平台管理员启用 SMTP 发信");
    }

    public void sendEmailCode(VerificationMessage msg) {
        resolveEmailChannel().sendCode(msg);
    }

    /**
     * 静默发送非核心通知邮件（如审核通过通知）：失败仅记警告，绝不抛出异常回滚主事务。
     */
    public boolean sendNotificationSilently(VerificationMessage msg) {
        if (msg == null || msg.target() == null || msg.target().isBlank()) {
            return false;
        }
        try {
            if (smtpEmailChannel != null && smtpEmailChannel.isReady()) {
                smtpEmailChannel.sendCode(msg);
                return true;
            }
            if (allowDevFallback && devLogChannel != null) {
                devLogChannel.sendCode(msg);
                return true;
            }
            return false;
        } catch (RuntimeException ex) {
            log.warn("verification_notification_silent_failure scene={} errorType={}",
                    msg.scene(), ex.getClass().getSimpleName());
            return false;
        }
    }
}
