package com.jiakao.ydt.billing;

import com.alipay.api.AlipayClient;
import com.alipay.api.internal.util.AlipaySignature;
import com.alipay.api.request.AlipayTradePagePayRequest;
import com.alipay.api.request.AlipayTradeQueryRequest;
import com.alipay.api.request.AlipayTradeRefundRequest;
import com.alipay.api.request.AlipayTradeWapPayRequest;
import com.alipay.api.response.AlipayTradePagePayResponse;
import com.alipay.api.response.AlipayTradeQueryResponse;
import com.alipay.api.response.AlipayTradeRefundResponse;
import com.alipay.api.response.AlipayTradeWapPayResponse;
import com.jiakao.ydt.billing.config.PaymentProperties;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import com.jiakao.ydt.billing.gateway.AlipaySdkPaymentGateway;
import com.jiakao.ydt.billing.gateway.LocalSandboxMockPaymentGateway;
import com.jiakao.ydt.billing.gateway.NotifyVerifyResult;
import com.jiakao.ydt.billing.gateway.PaymentCreateCommand;
import com.jiakao.ydt.billing.gateway.PaymentGatewayRouter;
import com.jiakao.ydt.billing.gateway.PaymentLaunchResult;
import com.jiakao.ydt.billing.gateway.RefundExecCommand;
import com.jiakao.ydt.billing.gateway.RefundExecResult;
import com.jiakao.ydt.billing.gateway.TradeQueryResult;
import com.jiakao.ydt.billing.mapper.BizPaymentTransactionMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.InetAddress;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PaymentGatewayAndAlipayTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    @Test
    void paymentPropertiesDefaultsKeepReconcileDisabledInPojoAndZeroFeeRate() {
        PaymentProperties props = new PaymentProperties();
        assertThat(props.getProvider()).isEqualTo("auto");
        assertThat(props.getPlatformFeeRate()).isEqualByComparingTo("0.00");
        assertThat(props.getOrderExpireMinutes()).isEqualTo(30);
        assertThat(props.isReconcileEnabled()).isFalse();
        assertThat(props.getMock().isEnabled()).isTrue();
        assertThat(props.isAlipayConfigured()).isFalse();
    }

    @Test
    void routerSelectsMockWhenUnconfiguredAndSwitchesToAlipayWhenFourKeysConfigured() {
        PaymentProperties props = new PaymentProperties();
        Clock clock = Clock.fixed(Instant.parse("2026-12-30T10:00:00Z"), SHANGHAI);
        LocalSandboxMockPaymentGateway mockGateway = new LocalSandboxMockPaymentGateway(
                props, "jwt-secret-must-be-at-least-32-bytes-012345", null, clock);
        AlipaySdkPaymentGateway alipayGateway = new AlipaySdkPaymentGateway(
                props, cfg -> mock(AlipayClient.class), (p, k) -> true,
                host -> new InetAddress[]{InetAddress.getByAddress(new byte[]{110, 75, 1, 1})}, clock);
        PaymentGatewayRouter router = new PaymentGatewayRouter(props, alipayGateway, mockGateway);

        // auto + no alipay keys -> mock
        assertThat(router.resolveActiveGateway()).isSameAs(mockGateway);
        assertThat(router.isMockActive()).isTrue();

        // explicit alipay without keys -> fail-fast
        props.setProvider("alipay");
        assertThatThrownBy(router::resolveActiveGateway)
                .isInstanceOf(IllegalStateException.class);

        // auto + all 4 keys -> alipay
        props.setProvider("auto");
        props.getAlipay().setAppId("2021000123456789");
        props.getAlipay().setPrivateKey("dummy-private");
        props.getAlipay().setPublicKey("dummy-public");
        props.getAlipay().setGatewayUrl("https://openapi-sandbox.dl.alipaydev.com/gateway.do");
        assertThat(router.resolveActiveGateway()).isSameAs(alipayGateway);
        assertThat(router.isMockActive()).isFalse();
        assertThat(alipayGateway.providerCode()).isEqualTo("ALIPAY_SANDBOX");

        // production gateway url -> ALIPAY_PROD
        props.getAlipay().setGatewayUrl("https://openapi.alipay.com/gateway.do");
        assertThat(alipayGateway.providerCode()).isEqualTo("ALIPAY_PROD");

        // explicit mock when mock.enabled=false -> fail-fast
        props.setProvider("mock");
        props.getMock().setEnabled(false);
        assertThatThrownBy(router::resolveActiveGateway)
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void alipayGatewayUrlSsrfGuardBlocksLocalhostPrivateAndMetadataIps() {
        PaymentProperties props = new PaymentProperties();
        AlipaySdkPaymentGateway gateway = new AlipaySdkPaymentGateway(props);

        for (String badUrl : new String[]{
                "http://openapi.alipay.com/gateway.do",
                "https://localhost/gateway.do",
                "https://127.0.0.1:8080/gateway.do",
                "https://10.0.0.1/gateway.do",
                "https://172.16.0.5/gateway.do",
                "https://192.168.1.10/gateway.do",
                "https://169.254.169.254/latest/meta-data",
                "https://[::1]/gateway.do",
                "https://[fe80::1]/gateway.do",
                "https://[::ffff:127.0.0.1]/gateway.do",
                "https://user:pass@openapi.alipay.com/gateway.do"
        }) {
            assertThatThrownBy(() -> gateway.validateGatewayUrl(badUrl))
                    .as("SSRF guard must reject %s", badUrl)
                    .isInstanceOf(IllegalStateException.class);
        }

        assertThatCode(() -> gateway.validateGatewayUrl("https://openapi-sandbox.dl.alipaydev.com/gateway.do"))
                .doesNotThrowAnyException();
        assertThatCode(() -> gateway.validateGatewayUrl("https://openapi.alipay.com/gateway.do"))
                .doesNotThrowAnyException();
    }

    @Test
    void mockGatewaySignsVerifiesAndQueriesBothMemoryAndDbTrades() {
        PaymentProperties props = new PaymentProperties();
        props.getMock().setSecret("mock-secret-32-bytes-minimum-key-012345");
        Instant now = Instant.parse("2026-12-30T10:00:00Z");
        Clock clock = Clock.fixed(now, SHANGHAI);

        BizPaymentTransactionMapper txMapper = mock(BizPaymentTransactionMapper.class);
        LocalSandboxMockPaymentGateway gateway = new LocalSandboxMockPaymentGateway(props, "", txMapper, clock);

        LocalDateTime expire = LocalDateTime.now(clock).plusMinutes(30);
        PaymentLaunchResult page = gateway.createPagePay(new PaymentCreateCommand(
                "PAY202612300001", new BigDecimal("3680.00"), "C1 精品班", "全款", expire, null, null));
        assertThat(page.providerCode()).isEqualTo("LOCAL_MOCK");
        assertThat(page.channel()).isEqualTo("PC_PAGE");
        assertThat(page.payActionType()).isEqualTo("MOCK_CASHIER");
        assertThat(page.payUrl()).startsWith("/mock-cashier?outTradeNo=PAY202612300001");

        long expEpoch = expire.atZone(SHANGHAI).toEpochSecond();
        String sig = gateway.signMockParams("PAY202612300001", new BigDecimal("3680.00"), "PC_PAGE", expEpoch);
        assertThat(gateway.verifyMockSignature("PAY202612300001", new BigDecimal("3680.00"), "PC_PAGE", expEpoch, sig)).isTrue();
        assertThat(gateway.verifyMockSignature("PAY202612300001", new BigDecimal("0.01"), "PC_PAGE", expEpoch, sig)).isFalse();
        assertThat(gateway.verifyMockSignature("PAY202612300001", new BigDecimal("3680.00"), "WAP_H5", expEpoch, sig)).isFalse();
        assertThat(gateway.verifyMockSignature("PAY202612300001", new BigDecimal("3680.00"), "PC_PAGE",
                now.getEpochSecond() - 10, sig)).isFalse();

        // Memory pending -> DB fallback -> Memory paid override
        assertThat(gateway.queryTrade("PAY202612300001").tradeStatus()).isEqualTo("PENDING");
        BizPaymentTransaction dbTx = new BizPaymentTransaction();
        dbTx.setOutTradeNo("PAY_DB_1");
        dbTx.setStatus("SUCCESS");
        dbTx.setGatewayTradeNo("MOCK_GW_1");
        dbTx.setAmount(new BigDecimal("1000.00"));
        when(txMapper.selectByOutTradeNo("PAY_DB_1")).thenReturn(dbTx);
        TradeQueryResult dbQuery = gateway.queryTrade("PAY_DB_1");
        assertThat(dbQuery.found()).isTrue();
        assertThat(dbQuery.tradeStatus()).isEqualTo("PAID");

        gateway.markMockTradePaid("PAY202612300001", "MOCK_GW_99", new BigDecimal("3680.00"));
        TradeQueryResult paidQuery = gateway.queryTrade("PAY202612300001");
        assertThat(paidQuery.tradeStatus()).isEqualTo("PAID");
        assertThat(paidQuery.gatewayTradeNo()).isEqualTo("MOCK_GW_99");

        RefundExecResult refund = gateway.refund(new RefundExecCommand(
                "PAY202612300001", "MOCK_GW_99", "REF001", new BigDecimal("3680.00"), "退学退款"));
        assertThat(refund.success()).isTrue();
        assertThat(refund.gatewayRefundNo()).isEqualTo("MOCK_RF_REF001");
    }

    @Test
    void alipaySdkGatewayHandlesPageWapRsa2VerifyQueryAndIdempotentRefund() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair kp = kpg.generateKeyPair();
        String privateKey = Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded());
        String publicKey = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());

        PaymentProperties props = new PaymentProperties();
        props.setProvider("alipay");
        props.getAlipay().setAppId("2021000999888777");
        props.getAlipay().setPrivateKey(privateKey);
        props.getAlipay().setPublicKey(publicKey);
        props.getAlipay().setGatewayUrl("https://openapi-sandbox.dl.alipaydev.com/gateway.do");

        Clock clock = Clock.fixed(Instant.parse("2026-12-30T10:00:00Z"), SHANGHAI);
        AlipayClient mockClient = mock(AlipayClient.class);

        AlipayTradePagePayResponse pageResp = new AlipayTradePagePayResponse();
        pageResp.setCode("10000");
        pageResp.setBody("https://openapi-sandbox.dl.alipaydev.com/gateway.do?sign=abc");
        when(mockClient.pageExecute(any(AlipayTradePagePayRequest.class), eq("GET"))).thenReturn(pageResp);

        AlipayTradeWapPayResponse wapResp = new AlipayTradeWapPayResponse();
        wapResp.setCode("10000");
        wapResp.setBody("<form name='punchout_form'></form>");
        when(mockClient.pageExecute(any(AlipayTradeWapPayRequest.class), eq("GET"))).thenReturn(wapResp);
        when(mockClient.pageExecute(any(AlipayTradeWapPayRequest.class))).thenReturn(wapResp);

        AlipaySdkPaymentGateway gateway = new AlipaySdkPaymentGateway(
                props,
                cfg -> mockClient,
                (params, pubKey) -> AlipaySignature.rsaCheckV1(params, pubKey, "UTF-8", "RSA2"),
                host -> new InetAddress[]{InetAddress.getByAddress(new byte[]{110, 75, 1, 1})},
                clock);

        LocalDateTime expire = LocalDateTime.now(clock).plusMinutes(25);
        PaymentLaunchResult pageLaunch = gateway.createPagePay(new PaymentCreateCommand(
                "PAY_ALI_1", new BigDecimal("2800.00"), "C1 特惠班", "首期", expire, null, null));
        assertThat(pageLaunch.payActionType()).isEqualTo("REDIRECT_URL");
        assertThat(pageLaunch.channel()).isEqualTo("PC_PAGE");

        PaymentLaunchResult wapLaunch = gateway.createWapPay(new PaymentCreateCommand(
                "PAY_ALI_2", new BigDecimal("2800.00"), "C1 特惠班", "首期", expire, null, null));
        assertThat(wapLaunch.payActionType()).isEqualTo("HTML_FORM");
        assertThat(wapLaunch.channel()).isEqualTo("WAP_H5");

        // Real RSA2 signature verification with AlipaySignature.rsaCheckV1
        Map<String, String> notifyParams = new LinkedHashMap<>();
        notifyParams.put("app_id", "2021000999888777");
        notifyParams.put("out_trade_no", "PAY_ALI_1");
        notifyParams.put("trade_no", "202612302200140001");
        notifyParams.put("trade_status", "TRADE_SUCCESS");
        notifyParams.put("total_amount", "2800.00");
        notifyParams.put("gmt_payment", "2026-12-30 18:05:00");
        notifyParams.put("sign_type", "RSA2");
        String signContent = AlipaySignature.getSignCheckContentV1(notifyParams);
        String signature = AlipaySignature.rsa256Sign(signContent, privateKey, "UTF-8");
        notifyParams.put("sign", signature);

        NotifyVerifyResult verified = gateway.verifyNotify(notifyParams);
        assertThat(verified.signatureValid()).isTrue();
        assertThat(verified.tradeStatus()).isEqualTo("PAID");
        assertThat(verified.buyerAmount()).isEqualByComparingTo("2800.00");
        assertThat(verified.sanitizedPayload()).doesNotContain(signature).doesNotContain(privateKey);

        // Tamper amount -> invalid
        Map<String, String> tampered = new LinkedHashMap<>(notifyParams);
        tampered.put("total_amount", "0.01");
        assertThat(gateway.verifyNotify(tampered).signatureValid()).isFalse();

        // Mismatched app_id -> invalid even with re-signed payload
        Map<String, String> wrongApp = new LinkedHashMap<>(notifyParams);
        wrongApp.remove("sign");
        wrongApp.put("app_id", "999999");
        wrongApp.put("sign", AlipaySignature.rsa256Sign(AlipaySignature.getSignCheckContentV1(wrongApp), privateKey, "UTF-8"));
        assertThat(gateway.verifyNotify(wrongApp).signatureValid()).isFalse();

        // Query status mapping
        AlipayTradeQueryResponse qResp = new AlipayTradeQueryResponse();
        qResp.setCode("10000");
        qResp.setOutTradeNo("PAY_ALI_1");
        qResp.setTradeNo("202612302200140001");
        qResp.setTradeStatus("TRADE_FINISHED");
        qResp.setTotalAmount("2800.00");
        qResp.setSendPayDate(new Date(clock.instant().toEpochMilli()));
        when(mockClient.execute(any(AlipayTradeQueryRequest.class))).thenReturn(qResp);
        TradeQueryResult qr = gateway.queryTrade("PAY_ALI_1");
        assertThat(qr.found()).isTrue();
        assertThat(qr.tradeStatus()).isEqualTo("PAID");

        qResp.setTradeStatus("TRADE_CLOSED");
        assertThat(gateway.queryTrade("PAY_ALI_1").tradeStatus()).isEqualTo("CLOSED");
        qResp.setTradeStatus("WAIT_BUYER_PAY");
        assertThat(gateway.queryTrade("PAY_ALI_1").tradeStatus()).isEqualTo("PENDING");

        // Refund accepts fund_change="Y" and idempotent retry fund_change="N"
        AlipayTradeRefundResponse rfResp = new AlipayTradeRefundResponse();
        rfResp.setCode("10000");
        rfResp.setTradeNo("202612302200140001");
        rfResp.setFundChange("Y");
        when(mockClient.execute(any(AlipayTradeRefundRequest.class))).thenReturn(rfResp);
        RefundExecResult rf1 = gateway.refund(new RefundExecCommand(
                "PAY_ALI_1", "202612302200140001", "REF_1", new BigDecimal("2800.00"), "退费"));
        assertThat(rf1.success()).isTrue();
        assertThat(rf1.fundChange()).isEqualTo("Y");

        rfResp.setFundChange("N");
        RefundExecResult rf2 = gateway.refund(new RefundExecCommand(
                "PAY_ALI_1", "202612302200140001", "REF_1", new BigDecimal("2800.00"), "退费重试"));
        assertThat(rf2.success()).isTrue();
        assertThat(rf2.fundChange()).isEqualTo("N");

        rfResp.setCode("40004");
        rfResp.setSubCode("ACQ.TRADE_HAS_FINISHED");
        rfResp.setSubMsg("已超退款期限");
        rfResp.setFundChange(null);
        RefundExecResult rfFail = gateway.refund(new RefundExecCommand(
                "PAY_ALI_1", "202612302200140001", "REF_2", new BigDecimal("100.00"), "超期"));
        assertThat(rfFail.success()).isFalse();
        assertThat(rfFail.errorMessage()).contains("ACQ.TRADE_HAS_FINISHED").doesNotContain(privateKey);
    }
}
