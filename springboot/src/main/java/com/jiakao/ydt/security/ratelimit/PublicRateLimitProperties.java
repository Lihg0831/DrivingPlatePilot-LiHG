package com.jiakao.ydt.security.ratelimit;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 非 AI 公共与写路径接口限流配置（§4.4）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.security.rate-limit")
public class PublicRateLimitProperties {

    private boolean enabled = true;
    private int loginPerMinute = 30;
    private int registerPerTenMinutes = 10;
    private int captchaPerMinute = 30;
    private int resetCodePerHour = 10;
    private int resetCodeEmailCooldownSeconds = 60;
    private int passwordResetPerMinute = 10;
    private int refreshPerMinute = 30;
    private int guestChatPerMinute = 20;
    private int feedbackPerTenMinutes = 10;
    private int fileUploadPerMinute = 20;
    private int guestFileUploadPerTenMinutes = 5;
    private int onboardingUploadPerTenMinutes = 10;
    private int paymentLaunchPerMinute = 20;
    private int alipayNotifyPerMinute = 120;
    private int mockCashierPerMinute = 30;
    private int billingOrderCreatePerTenMinutes = 15;
    private int publicPackagesPerMinute = 60;
    private int studyPlusPublicPerMinute = 60;
    private int studyPlusMnemonicPerMinute = 30;
    private int externalReminderTestPerTenMinutes = 10;
}
