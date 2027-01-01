package com.jiakao.ydt.billing.gateway;

import com.alipay.api.AlipayApiException;
import com.alipay.api.AlipayClient;
import com.alipay.api.DefaultAlipayClient;
import com.alipay.api.domain.AlipayTradePagePayModel;
import com.alipay.api.domain.AlipayTradeQueryModel;
import com.alipay.api.domain.AlipayTradeRefundModel;
import com.alipay.api.domain.AlipayTradeWapPayModel;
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
import com.jiakao.ydt.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 支付宝官方 SDK 网关适配器（支持沙箱/生产四项环境变量一键切换）。
 */
@Slf4j
public class AlipaySdkPaymentGateway implements PaymentGateway {

    public static final String PROVIDER_ALIPAY_SANDBOX = "ALIPAY_SANDBOX";
    public static final String PROVIDER_ALIPAY_PROD = "ALIPAY_PROD";

    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter ALIPAY_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final List<String> SAFE_NOTIFY_KEYS = List.of(
            "notify_id", "notify_type", "notify_time", "app_id",
            "out_trade_no", "trade_no", "trade_status", "total_amount", "buyer_pay_amount", "gmt_payment"
    );

    @FunctionalInterface
    public interface AlipayClientFactory {
        AlipayClient create(PaymentProperties.Alipay config);
    }

    @FunctionalInterface
    public interface SignatureVerifier {
        boolean verifyRsa2(Map<String, String> params, String publicKey) throws AlipayApiException;
    }

    @FunctionalInterface
    public interface DnsResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private final PaymentProperties properties;
    private final AlipayClientFactory clientFactory;
    private final SignatureVerifier signatureVerifier;
    private final DnsResolver dnsResolver;
    private final Clock clock;

    private volatile String cachedClientFingerprint;
    private volatile AlipayClient cachedClient;

    public AlipaySdkPaymentGateway(PaymentProperties properties) {
        this(
                properties,
                cfg -> new DefaultAlipayClient(
                        cfg.getGatewayUrl().trim(),
                        cfg.getAppId().trim(),
                        cfg.getPrivateKey().trim(),
                        "json",
                        "UTF-8",
                        cfg.getPublicKey().trim(),
                        "RSA2"
                ),
                (params, publicKey) -> AlipaySignature.rsaCheckV1(params, publicKey, "UTF-8", "RSA2"),
                InetAddress::getAllByName,
                Clock.system(SHANGHAI_ZONE)
        );
    }

    public AlipaySdkPaymentGateway(
            PaymentProperties properties,
            AlipayClientFactory clientFactory,
            SignatureVerifier signatureVerifier,
            DnsResolver dnsResolver,
            Clock clock) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.clientFactory = Objects.requireNonNull(clientFactory, "clientFactory");
        this.signatureVerifier = Objects.requireNonNull(signatureVerifier, "signatureVerifier");
        this.dnsResolver = Objects.requireNonNull(dnsResolver, "dnsResolver");
        this.clock = clock == null ? Clock.system(SHANGHAI_ZONE) : clock;
    }

    @Override
    public String providerCode() {
        PaymentProperties.Alipay cfg = properties.getAlipay();
        String url = cfg == null || cfg.getGatewayUrl() == null
                ? ""
                : cfg.getGatewayUrl().toLowerCase(Locale.ROOT);
        return url.contains("alipaydev.com") ? PROVIDER_ALIPAY_SANDBOX : PROVIDER_ALIPAY_PROD;
    }

    public void validateConfig() {
        PaymentProperties.Alipay cfg = properties.getAlipay();
        if (cfg == null
                || isBlank(cfg.getAppId())
                || isBlank(cfg.getPrivateKey())
                || isBlank(cfg.getPublicKey())
                || isBlank(cfg.getGatewayUrl())) {
            throw new IllegalStateException("支付宝配置不完整，需设置 ALIPAY_APP_ID / ALIPAY_PRIVATE_KEY / ALIPAY_PUBLIC_KEY / ALIPAY_GATEWAY_URL");
        }
        validateGatewayUrl(cfg.getGatewayUrl());
    }

    public void validateGatewayUrl(String rawUrl) {
        if (isBlank(rawUrl)) {
            throw new IllegalStateException("支付宝网关地址不能为空");
        }
        URI uri;
        try {
            uri = new URI(rawUrl.trim());
        } catch (URISyntaxException ex) {
            throw new IllegalStateException("支付宝网关地址格式非法");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalStateException("支付宝网关地址必须使用 HTTPS 协议");
        }
        if (uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
            throw new IllegalStateException("支付宝网关地址不允许包含用户信息或锚点");
        }
        String rawHost = uri.getHost();
        if (isBlank(rawHost)) {
            throw new IllegalStateException("支付宝网关地址缺少有效主机名");
        }
        String host = unbracketIpv6(rawHost.trim()).toLowerCase(Locale.ROOT);
        if ("localhost".equals(host)
                || host.endsWith(".localhost")
                || host.endsWith(".local")
                || host.endsWith(".internal")
                || "metadata.google.internal".equals(host)) {
            throw new IllegalStateException("支付宝网关地址命中禁止访问的本地或内网域名");
        }
        if (isIpLiteral(host)) {
            try {
                InetAddress addr = InetAddress.getByName(host);
                if (isDisallowedAddress(addr)) {
                    throw new IllegalStateException("支付宝网关地址不允许指向内网、回环或云元数据 IP");
                }
            } catch (UnknownHostException ex) {
                throw new IllegalStateException("支付宝网关 IP 地址解析失败");
            }
            return;
        }
        try {
            InetAddress[] resolved = dnsResolver.resolve(host);
            if (resolved != null) {
                for (InetAddress addr : resolved) {
                    if (isDisallowedAddress(addr)) {
                        throw new IllegalStateException("支付宝网关域名解析到禁止访问的内网或元数据 IP");
                    }
                }
            }
        } catch (UnknownHostException ex) {
            // 离线单测或构建环境允许未联网解析官方公共域名，其余已通过协议与保留域校验
            log.debug("alipay_gateway_dns_skipped host={}", host);
        }
    }

    @Override
    public PaymentLaunchResult createPagePay(PaymentCreateCommand cmd) {
        validateCreateCommand(cmd);
        AlipayClient client = getOrCreateClient();
        PaymentProperties.Alipay cfg = properties.getAlipay();

        AlipayTradePagePayRequest req = new AlipayTradePagePayRequest();
        req.setNotifyUrl(firstNonBlank(cmd.notifyUrl(), cfg.getNotifyUrl()));
        req.setReturnUrl(firstNonBlank(cmd.returnUrl(), cfg.getReturnUrl()));

        AlipayTradePagePayModel model = new AlipayTradePagePayModel();
        model.setOutTradeNo(cmd.outTradeNo());
        model.setTotalAmount(formatAmount(cmd.amount()));
        model.setSubject(truncate(cmd.subject(), 128, "驾校学费"));
        if (!isBlank(cmd.body())) {
            model.setBody(truncate(cmd.body(), 256, null));
        }
        model.setProductCode("FAST_INSTANT_TRADE_PAY");
        if (cmd.timeExpire() != null) {
            model.setTimeExpire(formatAlipayTime(cmd.timeExpire()));
        }
        req.setBizModel(model);

        try {
            AlipayTradePagePayResponse getResp = client.pageExecute(req, "GET");
            if (getResp != null && getResp.isSuccess() && looksLikeHttpUrl(getResp.getBody())) {
                return new PaymentLaunchResult(
                        providerCode(), "PC_PAGE", "REDIRECT_URL", getResp.getBody().trim(), null, cmd.timeExpire());
            }
            AlipayTradePagePayResponse postResp = client.pageExecute(req);
            if (postResp != null && postResp.isSuccess() && !isBlank(postResp.getBody())) {
                return new PaymentLaunchResult(
                        providerCode(), "PC_PAGE", "HTML_FORM", null, postResp.getBody(), cmd.timeExpire());
            }
            throw new BusinessException(502, "支付宝 PC 收银台创建失败: " + sanitizeResponseError(getResp));
        } catch (AlipayApiException ex) {
            log.warn("alipay_page_pay_error outTradeNo={} errCode={}", cmd.outTradeNo(), ex.getErrCode());
            throw new BusinessException(502, "调用支付宝 PC 支付失败，请稍后重试");
        }
    }

    @Override
    public PaymentLaunchResult createWapPay(PaymentCreateCommand cmd) {
        validateCreateCommand(cmd);
        AlipayClient client = getOrCreateClient();
        PaymentProperties.Alipay cfg = properties.getAlipay();

        AlipayTradeWapPayRequest req = new AlipayTradeWapPayRequest();
        req.setNotifyUrl(firstNonBlank(cmd.notifyUrl(), cfg.getNotifyUrl()));
        req.setReturnUrl(firstNonBlank(cmd.returnUrl(), cfg.getReturnUrl()));

        AlipayTradeWapPayModel model = new AlipayTradeWapPayModel();
        model.setOutTradeNo(cmd.outTradeNo());
        model.setTotalAmount(formatAmount(cmd.amount()));
        model.setSubject(truncate(cmd.subject(), 128, "驾校学费"));
        if (!isBlank(cmd.body())) {
            model.setBody(truncate(cmd.body(), 256, null));
        }
        model.setProductCode("QUICK_WAP_WAY");
        if (cmd.timeExpire() != null) {
            model.setTimeExpire(formatAlipayTime(cmd.timeExpire()));
        }
        req.setBizModel(model);

        try {
            AlipayTradeWapPayResponse getResp = client.pageExecute(req, "GET");
            if (getResp != null && getResp.isSuccess() && looksLikeHttpUrl(getResp.getBody())) {
                return new PaymentLaunchResult(
                        providerCode(), "WAP_H5", "REDIRECT_URL", getResp.getBody().trim(), null, cmd.timeExpire());
            }
            AlipayTradeWapPayResponse postResp = client.pageExecute(req);
            if (postResp != null && postResp.isSuccess() && !isBlank(postResp.getBody())) {
                return new PaymentLaunchResult(
                        providerCode(), "WAP_H5", "HTML_FORM", null, postResp.getBody(), cmd.timeExpire());
            }
            throw new BusinessException(502, "支付宝 H5 收银台创建失败: " + sanitizeResponseError(getResp));
        } catch (AlipayApiException ex) {
            log.warn("alipay_wap_pay_error outTradeNo={} errCode={}", cmd.outTradeNo(), ex.getErrCode());
            throw new BusinessException(502, "调用支付宝手机支付失败，请稍后重试");
        }
    }

    @Override
    public TradeQueryResult queryTrade(String outTradeNo) {
        if (isBlank(outTradeNo)) {
            return new TradeQueryResult(false, "UNKNOWN", outTradeNo, null, null, null, "交易号为空");
        }
        AlipayClient client = getOrCreateClient();
        AlipayTradeQueryRequest req = new AlipayTradeQueryRequest();
        AlipayTradeQueryModel model = new AlipayTradeQueryModel();
        model.setOutTradeNo(outTradeNo.trim());
        req.setBizModel(model);
        try {
            AlipayTradeQueryResponse resp = client.execute(req);
            if (resp == null || !resp.isSuccess()) {
                return new TradeQueryResult(
                        false,
                        "UNKNOWN",
                        outTradeNo,
                        null,
                        null,
                        null,
                        sanitizeResponseError(resp));
            }
            String mappedStatus = mapAlipayTradeStatus(resp.getTradeStatus());
            BigDecimal buyerAmount = parseDecimalSafe(resp.getTotalAmount());
            LocalDateTime paidAt = toShanghaiDateTime(resp.getSendPayDate());
            return new TradeQueryResult(
                    true,
                    mappedStatus,
                    firstNonBlank(resp.getOutTradeNo(), outTradeNo),
                    resp.getTradeNo(),
                    buyerAmount,
                    paidAt,
                    resp.getTradeStatus());
        } catch (AlipayApiException ex) {
            log.warn("alipay_query_error outTradeNo={} errCode={}", outTradeNo, ex.getErrCode());
            return new TradeQueryResult(false, "UNKNOWN", outTradeNo, null, null, null, "查询网关异常");
        }
    }

    @Override
    public RefundExecResult refund(RefundExecCommand cmd) {
        if (cmd == null || isBlank(cmd.outTradeNo()) || isBlank(cmd.refundNo())
                || cmd.refundAmount() == null || cmd.refundAmount().compareTo(BigDecimal.ZERO) <= 0) {
            return new RefundExecResult(false, null, null, "退款参数不完整");
        }
        AlipayClient client = getOrCreateClient();
        AlipayTradeRefundRequest req = new AlipayTradeRefundRequest();
        AlipayTradeRefundModel model = new AlipayTradeRefundModel();
        model.setOutTradeNo(cmd.outTradeNo());
        if (!isBlank(cmd.gatewayTradeNo())) {
            model.setTradeNo(cmd.gatewayTradeNo());
        }
        model.setRefundAmount(formatAmount(cmd.refundAmount()));
        model.setOutRequestNo(cmd.refundNo());
        model.setRefundReason(truncate(cmd.reason(), 200, "学员申请学费原路退款"));
        req.setBizModel(model);

        try {
            AlipayTradeRefundResponse resp = client.execute(req);
            if (resp != null && resp.isSuccess()
                    && ("Y".equalsIgnoreCase(resp.getFundChange()) || "N".equalsIgnoreCase(resp.getFundChange()))) {
                String gwRefundNo = firstNonBlank(resp.getTradeNo(), "ALIPAY_RF_" + cmd.refundNo());
                return new RefundExecResult(true, gwRefundNo, resp.getFundChange().toUpperCase(Locale.ROOT), null);
            }
            return new RefundExecResult(
                    false,
                    null,
                    resp == null ? null : resp.getFundChange(),
                    sanitizeResponseError(resp));
        } catch (AlipayApiException ex) {
            log.warn("alipay_refund_error outTradeNo={} refundNo={} errCode={}",
                    cmd.outTradeNo(), cmd.refundNo(), ex.getErrCode());
            return new RefundExecResult(false, null, null, "调用支付宝退款接口异常");
        }
    }

    @Override
    public NotifyVerifyResult verifyNotify(Map<String, String> params) {
        if (params == null || params.isEmpty()) {
            return new NotifyVerifyResult(false, "UNKNOWN", null, null, null, null, null, "{}");
        }
        validateConfig();
        PaymentProperties.Alipay cfg = properties.getAlipay();
        String sanitized = buildSanitizedNotifyPayload(params);

        boolean rsaValid;
        try {
            rsaValid = signatureVerifier.verifyRsa2(params, cfg.getPublicKey().trim());
        } catch (AlipayApiException | RuntimeException ex) {
            log.warn("alipay_notify_verify_exception outTradeNo={}", params.get("out_trade_no"));
            rsaValid = false;
        }
        String notifyAppId = params.get("app_id");
        boolean appIdMatches = !isBlank(notifyAppId) && cfg.getAppId().trim().equals(notifyAppId.trim());
        boolean valid = rsaValid && appIdMatches;

        String mappedStatus = mapAlipayTradeStatus(params.get("trade_status"));
        BigDecimal buyerAmount = parseDecimalSafe(firstNonBlank(params.get("total_amount"), params.get("buyer_pay_amount")));
        LocalDateTime paidAt = parseAlipayDateTime(params.get("gmt_payment"));

        return new NotifyVerifyResult(
                valid,
                mappedStatus,
                params.get("out_trade_no"),
                params.get("trade_no"),
                notifyAppId,
                buyerAmount,
                paidAt,
                sanitized
        );
    }

    private AlipayClient getOrCreateClient() {
        validateConfig();
        PaymentProperties.Alipay cfg = properties.getAlipay();
        String fingerprint = cfg.getGatewayUrl().trim() + "|" + cfg.getAppId().trim()
                + "|" + Integer.toHexString(cfg.getPrivateKey().trim().hashCode())
                + "|" + Integer.toHexString(cfg.getPublicKey().trim().hashCode());
        AlipayClient local = cachedClient;
        if (local != null && fingerprint.equals(cachedClientFingerprint)) {
            return local;
        }
        synchronized (this) {
            if (cachedClient == null || !fingerprint.equals(cachedClientFingerprint)) {
                cachedClient = clientFactory.create(cfg);
                cachedClientFingerprint = fingerprint;
            }
            return cachedClient;
        }
    }

    private void validateCreateCommand(PaymentCreateCommand cmd) {
        if (cmd == null || isBlank(cmd.outTradeNo())
                || cmd.amount() == null || cmd.amount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(400, "支付请求参数无效");
        }
        if (cmd.timeExpire() != null && !cmd.timeExpire().isAfter(LocalDateTime.now(clock))) {
            throw new BusinessException(400, "支付已超过截止时间，请重新下单");
        }
    }

    public static String mapAlipayTradeStatus(String tradeStatus) {
        if (tradeStatus == null) {
            return "UNKNOWN";
        }
        return switch (tradeStatus.trim().toUpperCase(Locale.ROOT)) {
            case "TRADE_SUCCESS", "TRADE_FINISHED" -> "PAID";
            case "TRADE_CLOSED" -> "CLOSED";
            case "WAIT_BUYER_PAY" -> "PENDING";
            default -> "UNKNOWN";
        };
    }

    private static String formatAmount(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String formatAlipayTime(LocalDateTime dt) {
        return dt.format(ALIPAY_TIME_FMT);
    }

    private static LocalDateTime toShanghaiDateTime(Date date) {
        if (date == null) {
            return null;
        }
        return LocalDateTime.ofInstant(date.toInstant(), SHANGHAI_ZONE);
    }

    private static LocalDateTime parseAlipayDateTime(String raw) {
        if (isBlank(raw)) {
            return null;
        }
        try {
            return LocalDateTime.parse(raw.trim(), ALIPAY_TIME_FMT);
        } catch (RuntimeException ex) {
            return null;
        }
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

    private static String sanitizeResponseError(com.alipay.api.AlipayResponse resp) {
        if (resp == null) {
            return "网关无响应";
        }
        String code = firstNonBlank(resp.getSubCode(), resp.getCode());
        String msg = firstNonBlank(resp.getSubMsg(), resp.getMsg());
        String combined = (code == null ? "" : code) + (msg == null ? "" : (code == null ? msg : (": " + msg)));
        if (combined.isBlank()) {
            return "网关返回失败";
        }
        return truncate(combined, 200, "网关返回失败");
    }

    private static String buildSanitizedNotifyPayload(Map<String, String> params) {
        Map<String, String> safe = new LinkedHashMap<>();
        for (String key : SAFE_NOTIFY_KEYS) {
            String val = params.get(key);
            if (!isBlank(val)) {
                safe.put(key, val);
            }
        }
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, String> e : safe.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append('"').append(escapeJson(e.getKey())).append("\":\"")
                    .append(escapeJson(e.getValue())).append('"');
        }
        sb.append('}');
        return sb.toString();
    }

    private static String escapeJson(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static boolean looksLikeHttpUrl(String body) {
        if (isBlank(body)) {
            return false;
        }
        String trimmed = body.trim().toLowerCase(Locale.ROOT);
        return trimmed.startsWith("https://") || trimmed.startsWith("http://");
    }

    private static String truncate(String raw, int maxLen, String fallback) {
        if (isBlank(raw)) {
            return fallback;
        }
        String trimmed = raw.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    private static String firstNonBlank(String a, String b) {
        if (!isBlank(a)) {
            return a.trim();
        }
        return isBlank(b) ? null : b.trim();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String unbracketIpv6(String host) {
        if (host.startsWith("[") && host.endsWith("]") && host.length() > 2) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }

    private static boolean isIpLiteral(String host) {
        if (host.contains(":")) {
            return true;
        }
        String[] parts = host.split("\\.", -1);
        if (parts.length == 4) {
            for (String p : parts) {
                if (p.isEmpty() || !p.chars().allMatch(Character::isDigit)) {
                    return false;
                }
            }
            return true;
        }
        return host.chars().allMatch(Character::isDigit);
    }

    private static boolean isDisallowedAddress(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int b0 = bytes[0] & 0xFF;
            int b1 = bytes[1] & 0xFF;
            return b0 == 0
                    || (b0 == 100 && b1 >= 64 && b1 <= 127)
                    || (b0 == 169 && b1 == 254)
                    || b0 >= 240;
        }
        if (bytes.length == 16) {
            int b0 = bytes[0] & 0xFF;
            int b1 = bytes[1] & 0xFF;
            if ((b0 & 0xFE) == 0xFC) {
                return true;
            }
            if (b0 == 0xFE && (b1 & 0xC0) == 0xC0) {
                return true;
            }
            if (isZeroRange(bytes, 0, 12)) {
                return isDisallowedEmbeddedIpv4(Arrays.copyOfRange(bytes, 12, 16));
            }
            if (isZeroRange(bytes, 0, 10)
                    && (bytes[10] & 0xFF) == 0xFF
                    && (bytes[11] & 0xFF) == 0xFF) {
                return isDisallowedEmbeddedIpv4(Arrays.copyOfRange(bytes, 12, 16));
            }
        }
        return false;
    }

    private static boolean isZeroRange(byte[] bytes, int from, int to) {
        for (int i = from; i < to; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean isDisallowedEmbeddedIpv4(byte[] ipv4) {
        try {
            return isDisallowedAddress(InetAddress.getByAddress(ipv4));
        } catch (UnknownHostException ex) {
            return true;
        }
    }
}
