package com.jiakao.ydt.billing.gateway;

import java.util.Map;

/**
 * 商用支付网关统一 SPI（支付宝官方 SDK 与本地沙箱模拟双实现）。
 */
public interface PaymentGateway {

    String providerCode();

    PaymentLaunchResult createPagePay(PaymentCreateCommand cmd);

    PaymentLaunchResult createWapPay(PaymentCreateCommand cmd);

    TradeQueryResult queryTrade(String outTradeNo);

    RefundExecResult refund(RefundExecCommand cmd);

    NotifyVerifyResult verifyNotify(Map<String, String> params);
}
