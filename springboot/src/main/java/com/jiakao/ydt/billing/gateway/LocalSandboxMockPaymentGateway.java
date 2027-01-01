package com.jiakao.ydt.billing.gateway;

import com.jiakao.ydt.billing.config.PaymentProperties;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import com.jiakao.ydt.billing.mapper.BizPaymentTransactionMapper;
import com.jiakao.ydt.common.exception.BusinessException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本地安全沙箱模拟收银台网关（无支付宝密钥时自动降级，使用 HMAC-SHA256 签名防篡改）。
 */
public class LocalSandboxMockPaymentGateway implements PaymentGateway {

    public static final String PROVIDER_LOCAL_MOCK = "LOCAL_MOCK";
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");

    public record MockTradeState(
            String tradeStatus,
            String gatewayTradeNo,
            BigDecimal buyerAmount,
            LocalDateTime paidAt
    ) {
    }

    private final PaymentProperties properties;
    private final String jwtSecret;
    private final BizPaymentTransactionMapper transactionMapper;
    private final Clock clock;
    private final Map<String, MockTradeState> tradeStates = new ConcurrentHashMap<>();

    public LocalSandboxMockPaymentGateway(
            PaymentProperties properties,
            String jwtSecret,
            BizPaymentTransactionMapper transactionMapper,
            Clock clock) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.jwtSecret = jwtSecret == null ? "" : jwtSecret;
        this.transactionMapper = transactionMapper;
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
    }

    @Override
    public String providerCode() {
        return PROVIDER_LOCAL_MOCK;
    }

    @Override
    public PaymentLaunchResult createPagePay(PaymentCreateCommand cmd) {
        return createCashierLaunch(cmd, "PC_PAGE");
    }

    @Override
    public PaymentLaunchResult createWapPay(PaymentCreateCommand cmd) {
        return createCashierLaunch(cmd, "WAP_H5");
    }

    private PaymentLaunchResult createCashierLaunch(PaymentCreateCommand cmd, String channel) {
        if (cmd == null || isBlank(cmd.outTradeNo())
                || cmd.amount() == null || cmd.amount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(400, "支付请求参数无效");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (cmd.timeExpire() != null && !cmd.timeExpire().isAfter(now)) {
            throw new BusinessException(400, "支付已超过截止时间，请重新下单");
        }
        long exp = resolveExpireEpochSecond(cmd.timeExpire());
        String sig = signMockParams(cmd.outTradeNo(), cmd.amount(), channel, exp);
        String amountStr = formatAmount(cmd.amount());
        String payUrl = "/mock-cashier?outTradeNo=" + urlEncode(cmd.outTradeNo())
                + "&amount=" + urlEncode(amountStr)
                + "&channel=" + urlEncode(channel)
                + "&exp=" + exp
                + "&sig=" + urlEncode(sig);
        tradeStates.putIfAbsent(cmd.outTradeNo(), new MockTradeState("PENDING", null, null, null));
        return new PaymentLaunchResult(PROVIDER_LOCAL_MOCK, channel, "MOCK_CASHIER", payUrl, null, cmd.timeExpire());
    }

    @Override
    public TradeQueryResult queryTrade(String outTradeNo) {
        if (isBlank(outTradeNo)) {
            return new TradeQueryResult(false, "UNKNOWN", outTradeNo, null, null, null, "交易号为空");
        }
        MockTradeState mem = tradeStates.get(outTradeNo);
        if (mem != null && !"PENDING".equals(mem.tradeStatus())) {
            return new TradeQueryResult(
                    true,
                    mem.tradeStatus(),
                    outTradeNo,
                    mem.gatewayTradeNo(),
                    mem.buyerAmount(),
                    mem.paidAt(),
                    "MOCK_" + mem.tradeStatus());
        }
        if (transactionMapper != null) {
            BizPaymentTransaction tx = transactionMapper.selectByOutTradeNo(outTradeNo);
            if (tx != null) {
                String status = switch (String.valueOf(tx.getStatus())) {
                    case "SUCCESS" -> "PAID";
                    case "CLOSED", "FAILED" -> "CLOSED";
                    case "WAIT_BUYER_PAY", "INIT" -> "PENDING";
                    default -> "UNKNOWN";
                };
                return new TradeQueryResult(
                        true,
                        status,
                        tx.getOutTradeNo(),
                        tx.getGatewayTradeNo(),
                        tx.getBuyerAmount() != null ? tx.getBuyerAmount() : tx.getAmount(),
                        tx.getPaidAt(),
                        "DB_" + tx.getStatus());
            }
        }
        if (mem != null) {
            return new TradeQueryResult(true, mem.tradeStatus(), outTradeNo, null, null, null, "MOCK_PENDING");
        }
        return new TradeQueryResult(false, "UNKNOWN", outTradeNo, null, null, null, "交易不存在");
    }

    @Override
    public RefundExecResult refund(RefundExecCommand cmd) {
        if (cmd == null || isBlank(cmd.outTradeNo()) || isBlank(cmd.refundNo())
                || cmd.refundAmount() == null || cmd.refundAmount().compareTo(BigDecimal.ZERO) <= 0) {
            return new RefundExecResult(false, null, null, "退款参数不完整");
        }
        return new RefundExecResult(true, "MOCK_RF_" + cmd.refundNo(), "Y", null);
    }

    @Override
    public NotifyVerifyResult verifyNotify(Map<String, String> params) {
        if (params == null || params.isEmpty()) {
            return new NotifyVerifyResult(false, "UNKNOWN", null, null, null, null, null, "{}");
        }
        String outTradeNo = params.get("out_trade_no");
        String amountStr = params.get("total_amount");
        String channel = params.get("channel");
        String expStr = params.get("exp");
        String sig = params.get("sig");

        BigDecimal amount = parseDecimalSafe(amountStr);
        long exp;
        try {
            exp = Long.parseLong(expStr == null ? "" : expStr.trim());
        } catch (NumberFormatException ex) {
            return new NotifyVerifyResult(false, "UNKNOWN", outTradeNo, null, null, amount, null, "{}");
        }
        boolean valid = verifyMockSignature(outTradeNo, amount, channel, exp, sig);
        String rawStatus = params.getOrDefault("trade_status", "PAID");
        String mappedStatus = switch (rawStatus.trim().toUpperCase()) {
            case "PAID", "TRADE_SUCCESS", "TRADE_FINISHED" -> "PAID";
            case "CLOSED", "TRADE_CLOSED" -> "CLOSED";
            case "PENDING", "WAIT_BUYER_PAY" -> "PENDING";
            default -> "UNKNOWN";
        };
        return new NotifyVerifyResult(
                valid,
                mappedStatus,
                outTradeNo,
                params.get("trade_no"),
                "LOCAL_MOCK",
                amount,
                LocalDateTime.now(clock),
                "{\"provider\":\"LOCAL_MOCK\",\"out_trade_no\":\"" + safeJson(outTradeNo) + "\"}"
        );
    }

    public String signMockParams(String outTradeNo, BigDecimal amount, String channel, long exp) {
        if (isBlank(outTradeNo) || amount == null || isBlank(channel)) {
            throw new IllegalArgumentException("模拟收银台签名参数不完整");
        }
        String payload = canonicalPayload(outTradeNo, amount, channel, exp);
        return hmacBase64Url(payload);
    }

    public boolean verifyMockSignature(String outTradeNo, BigDecimal amount, String channel, long exp, String sig) {
        if (isBlank(outTradeNo) || amount == null || amount.compareTo(BigDecimal.ZERO) <= 0
                || isBlank(channel) || isBlank(sig)) {
            return false;
        }
        if (exp < clock.instant().getEpochSecond()) {
            return false;
        }
        String expected = hmacBase64Url(canonicalPayload(outTradeNo, amount, channel, exp));
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                sig.getBytes(StandardCharsets.UTF_8));
    }

    public void markMockTradePaid(String outTradeNo, String gatewayTradeNo, BigDecimal buyerAmount) {
        if (isBlank(outTradeNo)) {
            return;
        }
        String gwNo = isBlank(gatewayTradeNo) ? ("MOCK_GW_" + outTradeNo) : gatewayTradeNo;
        tradeStates.put(outTradeNo, new MockTradeState("PAID", gwNo, buyerAmount, LocalDateTime.now(clock)));
    }

    public void markMockTradeClosed(String outTradeNo) {
        if (!isBlank(outTradeNo)) {
            tradeStates.put(outTradeNo, new MockTradeState("CLOSED", null, null, null));
        }
    }

    public void markMockTradePending(String outTradeNo) {
        if (!isBlank(outTradeNo)) {
            tradeStates.put(outTradeNo, new MockTradeState("PENDING", null, null, null));
        }
    }

    private long resolveExpireEpochSecond(LocalDateTime timeExpire) {
        if (timeExpire == null) {
            return clock.instant().getEpochSecond() + 1800L;
        }
        return timeExpire.atZone(SHANGHAI_ZONE).toEpochSecond();
    }

    private String canonicalPayload(String outTradeNo, BigDecimal amount, String channel, long exp) {
        return "MOCK_CASHIER:" + outTradeNo.trim() + ":" + formatAmount(amount) + ":" + channel.trim() + ":" + exp;
    }

    private String hmacBase64Url(String canonicalPayload) {
        byte[] secretBytes = resolveSecretBytes();
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secretBytes, "HmacSHA256"));
            byte[] digest = mac.doFinal(canonicalPayload.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 unavailable", ex);
        }
    }

    private byte[] resolveSecretBytes() {
        String mockSecret = properties.getMock() == null ? "" : properties.getMock().getSecret();
        String chosen = !isBlank(mockSecret) ? mockSecret.trim() : jwtSecret.trim();
        if (isBlank(chosen)) {
            throw new IllegalStateException("本地模拟支付签名密钥未配置（请设置 app.payment.mock.secret 或 jwt.secret）");
        }
        return chosen.getBytes(StandardCharsets.UTF_8);
    }

    private static String formatAmount(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static BigDecimal parseDecimalSafe(String raw) {
        if (isBlank(raw)) {
            return null;
        }
        try {
            return new BigDecimal(raw.trim()).setScale(2, RoundingMode.HALF_UP);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String urlEncode(String val) {
        return URLEncoder.encode(val, StandardCharsets.UTF_8);
    }

    private static String safeJson(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
