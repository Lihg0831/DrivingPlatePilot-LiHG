package com.jiakao.ydt.security.verify;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 阿里云短信验证通道预留 SPI 骨架（§4.3）：
 * 采购企业短信签名与模板资质后可无缝切换实现，当前默认关闭。
 */
@Component
public class AliyunSmsVerificationChannel implements VerificationChannel {

    public static final String CHANNEL_TYPE = "ALIYUN_SMS";

    private final boolean enabled;
    private final String accessKeyId;
    private final String signName;
    private final String templateCode;

    @Autowired
    public AliyunSmsVerificationChannel(
            @Value("${app.sms.aliyun.enabled:false}") boolean enabled,
            @Value("${app.sms.aliyun.access-key-id:}") String accessKeyId,
            @Value("${app.sms.aliyun.sign-name:}") String signName,
            @Value("${app.sms.aliyun.template-code:}") String templateCode) {
        this.enabled = enabled;
        this.accessKeyId = accessKeyId == null ? "" : accessKeyId.trim();
        this.signName = signName == null ? "" : signName.trim();
        this.templateCode = templateCode == null ? "" : templateCode.trim();
    }

    @Override
    public String channelType() {
        return CHANNEL_TYPE;
    }

    @Override
    public boolean isReady() {
        return enabled && !accessKeyId.isEmpty() && !signName.isEmpty() && !templateCode.isEmpty();
    }

    @Override
    public void sendCode(VerificationMessage msg) {
        throw new UnsupportedOperationException("阿里云短信通道尚未开通，请先使用邮箱验证码通道");
    }
}
