package com.jiakao.ydt.billing.gateway;

import com.jiakao.ydt.billing.config.PaymentProperties;
import com.jiakao.ydt.common.exception.BusinessException;

import java.util.Locale;
import java.util.Objects;

/**
 * 支付网关路由器：依据 {@code app.payment.provider}（auto | alipay | mock）动态选择通道并暴露 mock 激活门禁。
 */
public class PaymentGatewayRouter {

    private final PaymentProperties properties;
    private final AlipaySdkPaymentGateway alipayGateway;
    private final LocalSandboxMockPaymentGateway mockGateway;

    public PaymentGatewayRouter(
            PaymentProperties properties,
            AlipaySdkPaymentGateway alipayGateway,
            LocalSandboxMockPaymentGateway mockGateway) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.alipayGateway = Objects.requireNonNull(alipayGateway, "alipayGateway");
        this.mockGateway = Objects.requireNonNull(mockGateway, "mockGateway");
    }

    public PaymentGateway resolveActiveGateway() {
        String raw = properties.getProvider();
        String mode = raw == null || raw.isBlank() ? "auto" : raw.trim().toLowerCase(Locale.ROOT);
        boolean mockEnabled = properties.getMock() != null && properties.getMock().isEnabled();
        return switch (mode) {
            case "mock" -> {
                if (!mockEnabled) {
                    throw new IllegalStateException("app.payment.provider=mock 但 app.payment.mock.enabled=false");
                }
                yield mockGateway;
            }
            case "alipay" -> {
                alipayGateway.validateConfig();
                yield alipayGateway;
            }
            case "auto" -> {
                if (properties.isAlipayConfigured()) {
                    alipayGateway.validateConfig();
                    yield alipayGateway;
                }
                if (mockEnabled) {
                    yield mockGateway;
                }
                throw new IllegalStateException("未配置支付宝参数且本地模拟支付已禁用，无法路由支付网关");
            }
            default -> throw new IllegalStateException("不支持的支付提供方配置: " + raw);
        };
    }

    public boolean isMockActive() {
        return resolveActiveGateway() == mockGateway;
    }

    public PaymentGateway resolveForExistingProvider(String providerCode) {
        if (LocalSandboxMockPaymentGateway.PROVIDER_LOCAL_MOCK.equals(providerCode)) {
            return mockGateway;
        }
        if (AlipaySdkPaymentGateway.PROVIDER_ALIPAY_SANDBOX.equals(providerCode)
                || AlipaySdkPaymentGateway.PROVIDER_ALIPAY_PROD.equals(providerCode)) {
            return alipayGateway;
        }
        throw new BusinessException(400, "未知的支付网关提供方: " + providerCode);
    }

    public AlipaySdkPaymentGateway getAlipayGateway() {
        return alipayGateway;
    }

    public LocalSandboxMockPaymentGateway getMockGateway() {
        return mockGateway;
    }
}
