package com.jiakao.ydt.billing.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * 班型套餐、学费账单与支付网关配置（包 3 §3.2）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.payment")
public class PaymentProperties {

    /** 支付通道路由模式：auto | alipay | mock */
    private String provider = "auto";

    /** 平台服务费率 [0.0000, 0.3000]，默认 0.00 */
    private BigDecimal platformFeeRate = BigDecimal.ZERO;

    /** 首期未付自动关闭超时分钟数，默认 30 分钟 */
    private int orderExpireMinutes = 30;

    /** 定时对账查单开关（Java POJO 默认 false；application.yml 可覆写） */
    private boolean reconcileEnabled = false;

    /** 定时对账周期（毫秒），默认 120 秒 */
    private long reconcileIntervalMs = 120_000L;

    private Mock mock = new Mock();
    private Alipay alipay = new Alipay();

    public boolean isAlipayConfigured() {
        return alipay != null
                && isNotBlank(alipay.getAppId())
                && isNotBlank(alipay.getPrivateKey())
                && isNotBlank(alipay.getPublicKey())
                && isNotBlank(alipay.getGatewayUrl());
    }

    private static boolean isNotBlank(String value) {
        return value != null && !value.isBlank();
    }

    @Data
    public static class Mock {
        private boolean enabled = true;
        private String secret = "";
    }

    @Data
    public static class Alipay {
        private String appId = "";
        private String privateKey = "";
        private String publicKey = "";
        private String gatewayUrl = "https://openapi-sandbox.dl.alipaydev.com/gateway.do";
        private String notifyUrl = "http://127.0.0.1:8080/api/payments/alipay/notify";
        private String returnUrl = "http://127.0.0.1:5173/app/billing";
    }
}
