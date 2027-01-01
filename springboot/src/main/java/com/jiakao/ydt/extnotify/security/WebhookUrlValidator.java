package com.jiakao.ydt.extnotify.security;

import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.extnotify.config.ExternalReminderProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;

/**
 * 站外 Webhook 地址严格 SSRF 校验器与脱敏工具（保存前校验 + 投递前二次校验）。
 */
@Component
public class WebhookUrlValidator {

    private static final int MAX_WEBHOOK_URL_LENGTH = 512;
    private static final String INVALID_WEBHOOK_MSG = "Webhook 地址不合法或命中安全拦截策略";

    private final ExternalReminderProperties properties;
    private final DnsResolver dnsResolver;

    @Autowired
    public WebhookUrlValidator(ExternalReminderProperties properties) {
        this(properties, InetAddress::getAllByName);
    }

    public WebhookUrlValidator(ExternalReminderProperties properties, DnsResolver dnsResolver) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.dnsResolver = Objects.requireNonNull(dnsResolver, "dnsResolver must not be null");
    }

    public String validateAndNormalize(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw badRequest(INVALID_WEBHOOK_MSG);
        }
        String trimmed = rawUrl.trim();
        if (trimmed.length() > MAX_WEBHOOK_URL_LENGTH) {
            throw badRequest("Webhook 地址长度不能超过 512 个字符");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (Character.isISOControl(ch) || Character.isWhitespace(ch)) {
                throw badRequest(INVALID_WEBHOOK_MSG);
            }
        }
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException ex) {
            throw badRequest(INVALID_WEBHOOK_MSG);
        }

        String rawScheme = uri.getScheme();
        String rawHost = uri.getHost();
        if (rawScheme == null || rawHost == null || rawHost.isBlank()) {
            throw badRequest(INVALID_WEBHOOK_MSG);
        }
        String scheme = rawScheme.toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !("http".equals(scheme) && properties.isAllowHttpWebhook())) {
            throw badRequest("Webhook 地址仅支持 HTTPS 协议");
        }
        if (uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
            throw badRequest("Webhook 地址不允许包含用户信息或锚点片段");
        }
        int port = uri.getPort();
        if (port < -1 || port == 0 || port > 65535) {
            throw badRequest(INVALID_WEBHOOK_MSG);
        }

        String host = unbracketIpv6(rawHost.trim()).toLowerCase(Locale.ROOT);
        while (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        if (host.isEmpty()) {
            throw badRequest(INVALID_WEBHOOK_MSG);
        }
        if (isBlockedHostName(host)) {
            throw badRequest("Webhook 地址不允许指向本地或内网保留域名");
        }

        verifyPublicAddresses(host);
        return trimmed;
    }

    /**
     * 剥离 {@code ?query}、{@code #fragment} 及潜在 userinfo，仅保留 {@code scheme://host[:port]/path}。
     */
    public static String maskUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return null;
        }
        String trimmed = rawUrl.trim();
        try {
            URI uri = new URI(trimmed);
            String scheme = uri.getScheme();
            String rawHost = uri.getHost();
            if (scheme == null || rawHost == null || rawHost.isBlank()) {
                return "[INVALID_URL]";
            }
            String lowerScheme = scheme.toLowerCase(Locale.ROOT);
            String normalizedHost = rawHost.toLowerCase(Locale.ROOT);
            String host = normalizedHost.contains(":") && !normalizedHost.startsWith("[")
                    ? "[" + normalizedHost + "]"
                    : normalizedHost;
            int port = uri.getPort();
            boolean defaultPort = port == -1
                    || ("https".equals(lowerScheme) && port == 443)
                    || ("http".equals(lowerScheme) && port == 80);
            StringBuilder sb = new StringBuilder();
            sb.append(lowerScheme).append("://").append(host);
            if (!defaultPort) {
                sb.append(':').append(port);
            }
            String rawPath = uri.getRawPath();
            if (rawPath != null && !rawPath.isEmpty()) {
                sb.append(rawPath);
            }
            return sb.toString();
        } catch (URISyntaxException ex) {
            int qIdx = trimmed.indexOf('?');
            int fIdx = trimmed.indexOf('#');
            int cut = trimmed.length();
            if (qIdx >= 0) {
                cut = Math.min(cut, qIdx);
            }
            if (fIdx >= 0) {
                cut = Math.min(cut, fIdx);
            }
            String stripped = trimmed.substring(0, cut);
            return stripped.isBlank() ? "[INVALID_URL]" : stripped;
        }
    }

    private void verifyPublicAddresses(String host) {
        InetAddress[] addresses;
        try {
            addresses = dnsResolver.resolve(host);
        } catch (UnknownHostException | RuntimeException ex) {
            throw badRequest("Webhook 域名解析失败或不可达");
        }
        if (addresses == null || addresses.length == 0) {
            throw badRequest("Webhook 域名解析失败或不可达");
        }
        for (InetAddress address : addresses) {
            if (isDisallowedAddress(address)) {
                throw badRequest("Webhook 地址不允许指向内网、回环、链路本地或保留 IP");
            }
        }
    }

    private static boolean isBlockedHostName(String host) {
        return "localhost".equals(host)
                || host.endsWith(".localhost")
                || host.endsWith(".local")
                || host.endsWith(".internal")
                || "metadata.google.internal".equals(host)
                || "metadata".equals(host)
                || "instance-data".equals(host);
    }

    public static boolean isDisallowedAddress(InetAddress address) {
        if (address == null) {
            return true;
        }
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
            // 0.0.0.0/8, 100.64.0.0/10 (CGNAT), 169.254.0.0/16 (link-local/metadata), 240.0.0.0/4
            if (b0 == 0 || (b0 == 100 && b1 >= 64 && b1 <= 127) || (b0 == 169 && b1 == 254) || b0 >= 240) {
                return true;
            }
        } else if (bytes.length == 16) {
            int b0 = bytes[0] & 0xFF;
            int b1 = bytes[1] & 0xFF;
            int b2 = bytes[2] & 0xFF;
            int b3 = bytes[3] & 0xFF;
            int b4 = bytes[4] & 0xFF;
            int b5 = bytes[5] & 0xFF;
            // IPv6 Unique Local fc00::/7
            if ((b0 & 0xFE) == 0xFC) {
                return true;
            }
            // Deprecated IPv6 site-local fec0::/10
            if (b0 == 0xFE && (b1 & 0xC0) == 0xC0) {
                return true;
            }
            // IPv4-compatible IPv6 ::/96
            if (isZeroRange(bytes, 0, 12)) {
                return isDisallowedEmbeddedIpv4(Arrays.copyOfRange(bytes, 12, 16));
            }
            // IPv4-mapped IPv6 ::ffff:0:0/96
            if (isZeroRange(bytes, 0, 10)
                    && (bytes[10] & 0xFF) == 0xFF
                    && (bytes[11] & 0xFF) == 0xFF) {
                return isDisallowedEmbeddedIpv4(Arrays.copyOfRange(bytes, 12, 16));
            }
            // NAT64 well-known prefix 64:ff9b::/96 and local-use NAT64 64:ff9b:1::/48
            if (b0 == 0x00 && b1 == 0x64 && b2 == 0xFF && b3 == 0x9B
                    && (isZeroRange(bytes, 4, 12) || (b4 == 0x00 && b5 == 0x01))) {
                return isDisallowedEmbeddedIpv4(Arrays.copyOfRange(bytes, 12, 16));
            }
            // 6to4 2002::/16 (embedded IPv4 in bytes[2..5])
            if (b0 == 0x20 && b1 == 0x02) {
                return isDisallowedEmbeddedIpv4(Arrays.copyOfRange(bytes, 2, 6));
            }
            // Teredo 2001:0000::/32 (obfuscated client IPv4 XOR 0xFF in bytes[12..15])
            if (b0 == 0x20 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) {
                return isDisallowedEmbeddedIpv4(new byte[]{
                        (byte) (bytes[12] ^ 0xFF),
                        (byte) (bytes[13] ^ 0xFF),
                        (byte) (bytes[14] ^ 0xFF),
                        (byte) (bytes[15] ^ 0xFF)
                });
            }
        }
        return false;
    }

    private static boolean isZeroRange(byte[] bytes, int fromInclusive, int toExclusive) {
        for (int i = fromInclusive; i < toExclusive; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean isDisallowedEmbeddedIpv4(byte[] ipv4Bytes) {
        try {
            return isDisallowedAddress(InetAddress.getByAddress(ipv4Bytes));
        } catch (UnknownHostException ex) {
            return true;
        }
    }

    private static String unbracketIpv6(String host) {
        if (host.startsWith("[") && host.endsWith("]") && host.length() > 2) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }

    private static BusinessException badRequest(String msg) {
        return new BusinessException(ResultCode.BAD_REQUEST.getCode(), msg);
    }

    @FunctionalInterface
    public interface DnsResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }
}
