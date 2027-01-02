package com.jiakao.ydt.security.verify;

/**
 * 统一验证码与安全通知消息载体（§4.3 / FEAT-01 VerificationChannel SPI）。
 */
public record VerificationMessage(
        String target,
        String code,
        String scene,
        String subject,
        String title,
        String bodyText,
        int expireMinutes
) {

    public static final String SCENE_PASSWORD_RESET = "PASSWORD_RESET";
    public static final String SCENE_ONBOARDING_APPROVED = "ONBOARDING_APPROVED";
    public static final String SCENE_SMS_LOGIN = "LOGIN";
    public static final String SCENE_SMS_BIND_PHONE = "BIND_PHONE";
    public static final String SCENE_SMS_ACCOUNT_DELETE = "ACCOUNT_DELETE";

    public static VerificationMessage passwordResetCode(String email, String code, int expireMinutes) {
        return new VerificationMessage(
                email,
                code,
                SCENE_PASSWORD_RESET,
                "【驾考直通车】找回密码邮箱验证码",
                "找回密码安全验证",
                "您正在通过绑定邮箱重置账号登录密码，请在页面中输入以下 6 位一次性验证码：",
                Math.max(1, expireMinutes)
        );
    }

    public static VerificationMessage notification(String email, String scene, String subject, String title, String bodyText) {
        return new VerificationMessage(
                email,
                null,
                scene,
                subject,
                title,
                bodyText,
                0
        );
    }

    public static VerificationMessage smsOtp(String phone, String code, String scene, int expireMinutes) {
        return new VerificationMessage(
                phone,
                code,
                scene,
                "【驾考直通车】短信验证码",
                "短信安全验证",
                "您的短信验证码仅用于本次身份验证，请勿泄露给他人。",
                Math.max(1, expireMinutes)
        );
    }

    public static VerificationMessage smsNotification(String phone, String scene, String title, String bodyText) {
        return new VerificationMessage(
                phone,
                null,
                scene,
                "【驾考直通车】" + (title == null ? "消息通知" : title),
                title,
                bodyText,
                0
        );
    }
}
