package com.jiakao.ydt.agent.modelconfig;

import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Validates model URLs (SSRF/protocol/origin), provider consistency, key-origin binding,
 * and model names for role-agent configurations (SPEC-01 FR-01-03, NFR-01-03, §14.2, §17.3).
 */
@Component
public class AgentModelConfigValidator {

    private static final int MAX_BASE_URL_LENGTH = 512;
    private static final int MAX_MODEL_NAME_LENGTH = 128;
    private static final int MAX_CHANGE_NOTE_LENGTH = 255;
    private static final String INVALID_URL_MSG = "模型地址不合法或不允许访问";
    private static final String ORIGIN_CHANGED_MSG = "地址已更换，请重新输入该地址的 API Key";

    private final AgentModelConfigProperties properties;
    private final DnsResolver dnsResolver;

    @Autowired
    public AgentModelConfigValidator(AgentModelConfigProperties properties) {
        this(properties, InetAddress::getAllByName);
    }

    public AgentModelConfigValidator(AgentModelConfigProperties properties, DnsResolver dnsResolver) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.dnsResolver = Objects.requireNonNull(dnsResolver, "dnsResolver must not be null");
    }

    public String validateAndNormalizeBaseUrl(String rawUrl) {
        URI uri = parseStrictUri(rawUrl);
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !("http".equals(scheme) && properties.isAllowHttp())) {
            throw badRequest(INVALID_URL_MSG);
        }

        String host = uri.getHost().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        if (port < -1 || port == 0 || port > 65535) {
            throw badRequest(INVALID_URL_MSG);
        }

        Set<String> allowlist = normalizedAllowlist();
        boolean explicitlyWhitelisted = !allowlist.isEmpty() && allowlist.contains(host);
        if (!allowlist.isEmpty() && !explicitlyWhitelisted) {
            throw badRequest(INVALID_URL_MSG);
        }

        boolean allowPrivateForHost = properties.isAllowPrivateAddresses() && explicitlyWhitelisted;
        if (!allowPrivateForHost) {
            verifyPublicAddresses(host);
        }

        String origin = formatOrigin(scheme, host, port);
        String decodedPath = uri.normalize().getPath();
        if (decodedPath == null || decodedPath.isEmpty()) {
            return origin;
        }
        for (int i = 0; i < decodedPath.length(); i++) {
            if (Character.isISOControl(decodedPath.charAt(i))) {
                throw badRequest(INVALID_URL_MSG);
            }
        }
        String trimmedPath = decodedPath;
        while (trimmedPath.length() > 1 && trimmedPath.endsWith("/")) {
            trimmedPath = trimmedPath.substring(0, trimmedPath.length() - 1);
        }
        if ("/".equals(trimmedPath)) {
            return origin;
        }
        String canonicalPath = encodePathForOrigin(trimmedPath);
        String normalized = origin + canonicalPath;
        if (normalized.length() > MAX_BASE_URL_LENGTH) {
            throw badRequest(INVALID_URL_MSG);
        }
        return normalized;
    }

    public String normalizeOrigin(String rawUrl) {
        URI uri = parseStrictUri(rawUrl);
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !"http".equals(scheme)) {
            throw badRequest(INVALID_URL_MSG);
        }
        int port = uri.getPort();
        if (port < -1 || port == 0 || port > 65535) {
            throw badRequest(INVALID_URL_MSG);
        }
        return formatOrigin(scheme, uri.getHost().toLowerCase(Locale.ROOT), port);
    }

    public void validateProviderAndUrlConsistency(AgentModelProvider provider, String baseUrl) {
        Objects.requireNonNull(provider, "provider must not be null");
        URI uri = parseStrictUri(baseUrl);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        String rawPath = uri.normalize().getPath();
        String path = rawPath == null ? "" : rawPath.toLowerCase(Locale.ROOT);

        if (provider == AgentModelProvider.DASHSCOPE_NATIVE) {
            boolean isDashScopeHost = host.equals("dashscope.aliyuncs.com")
                    || host.endsWith(".dashscope.aliyuncs.com")
                    || host.endsWith(".maas.aliyuncs.com");
            if (!isDashScopeHost || path.contains("/compatible-mode")) {
                throw badRequest("协议类型与模型地址不匹配：OpenAI 兼容地址请选择 OPENAI_COMPATIBLE");
            }
        }
    }

    public void validateKeyActionPolicy(
            AgentModelApiKeyAction action,
            String newApiKey,
            String effectiveBaseUrl,
            String existingKeyBoundOrigin,
            boolean hasExistingKey,
            boolean isCustomUrl) {
        Objects.requireNonNull(action, "apiKeyAction must not be null");
        switch (action) {
            case KEEP -> {
                if (!hasExistingKey) {
                    throw badRequest("当前没有已保存的 API Key，请重新输入");
                }
                if (effectiveBaseUrl != null && !effectiveBaseUrl.isBlank()) {
                    String targetOrigin = normalizeOrigin(effectiveBaseUrl);
                    if (existingKeyBoundOrigin == null || !existingKeyBoundOrigin.equals(targetOrigin)) {
                        throw badRequest(ORIGIN_CHANGED_MSG);
                    }
                }
            }
            case REPLACE -> {
                if (newApiKey == null || newApiKey.isBlank()) {
                    throw badRequest("请输入新的 API Key");
                }
            }
            case CLEAR -> {
                if (isCustomUrl) {
                    throw badRequest("保留自定义模型地址时不能清空 API Key");
                }
            }
        }
    }

    public String validateAndNormalizeModelName(String rawModelName) {
        if (rawModelName == null || rawModelName.isBlank()) {
            throw badRequest("模型名称不能为空");
        }
        String trimmed = rawModelName.trim();
        if (trimmed.length() > MAX_MODEL_NAME_LENGTH) {
            throw badRequest("模型名称长度不能超过 128 个字符");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (Character.isISOControl(ch) || Character.isWhitespace(ch)) {
                throw badRequest("模型名称包含非法字符");
            }
        }
        return trimmed;
    }

    public String validateChangeNote(String changeNote) {
        if (changeNote == null) {
            return null;
        }
        String trimmed = changeNote.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_CHANGE_NOTE_LENGTH) {
            throw badRequest("变更说明长度不能超过 255 个字符");
        }
        return trimmed;
    }

    private URI parseStrictUri(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw badRequest(INVALID_URL_MSG);
        }
        String trimmed = rawUrl.trim();
        if (trimmed.length() > MAX_BASE_URL_LENGTH) {
            throw badRequest(INVALID_URL_MSG);
        }
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException ex) {
            throw badRequest(INVALID_URL_MSG);
        }
        if (uri.getScheme() == null || uri.getHost() == null || uri.getHost().isBlank()) {
            throw badRequest(INVALID_URL_MSG);
        }
        if (uri.getRawUserInfo() != null || uri.getRawFragment() != null || uri.getRawQuery() != null) {
            throw badRequest(INVALID_URL_MSG);
        }
        return uri;
    }

    private void verifyPublicAddresses(String host) {
        InetAddress[] addresses;
        try {
            addresses = dnsResolver.resolve(host);
        } catch (UnknownHostException | RuntimeException ex) {
            throw badRequest(INVALID_URL_MSG);
        }
        if (addresses == null || addresses.length == 0) {
            throw badRequest(INVALID_URL_MSG);
        }
        for (InetAddress address : addresses) {
            if (isDisallowedAddress(address)) {
                throw badRequest(INVALID_URL_MSG);
            }
        }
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
            // 0.0.0.0/8, 100.64.0.0/10 (CGNAT), 169.254.0.0/16 (link-local/metadata), 240.0.0.0/4
            if (b0 == 0 || (b0 == 100 && (b1 >= 64 && b1 <= 127)) || (b0 == 169 && b1 == 254) || b0 >= 240) {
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

    private static String encodePathForOrigin(String path) {
        try {
            String asciiUri = new URI("https", "example.com", path, null).toASCIIString();
            return asciiUri.substring("https://example.com".length());
        } catch (URISyntaxException ex) {
            throw badRequest(INVALID_URL_MSG);
        }
    }

    private Set<String> normalizedAllowlist() {
        if (properties.getAllowedHosts() == null || properties.getAllowedHosts().isEmpty()) {
            return Set.of();
        }
        return properties.getAllowedHosts().stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(s -> s.toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
    }

    private static String formatOrigin(String scheme, String host, int port) {
        boolean isDefaultPort = port == -1
                || ("https".equals(scheme) && port == 443)
                || ("http".equals(scheme) && port == 80);
        return isDefaultPort ? scheme + "://" + host : scheme + "://" + host + ":" + port;
    }

    private static BusinessException badRequest(String message) {
        return new BusinessException(ResultCode.BAD_REQUEST.getCode(), message);
    }

    @FunctionalInterface
    public interface DnsResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }
}
