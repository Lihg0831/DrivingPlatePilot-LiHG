package com.jiakao.ydt.storage;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * 纯 JDK 17 标准 AWS Signature Version 4（{@code AWS4-HMAC-SHA256}）签名器（包 2 §3.1）。
 * 零第三方 SDK 依赖，兼容 MinIO / 阿里云 OSS / 腾讯云 COS / AWS S3。
 */
public class AwsSigV4Signer {

    public static final String ALGORITHM = "AWS4-HMAC-SHA256";
    public static final String SERVICE_S3 = "s3";
    public static final String HEADER_AUTHORIZATION = "Authorization";
    public static final String HEADER_AMZ_DATE = "x-amz-date";
    public static final String HEADER_AMZ_CONTENT_SHA256 = "x-amz-content-sha256";

    private static final DateTimeFormatter AMZ_DATE_FORMATTER =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE_STAMP_FORMATTER =
            DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    public record SignedRequest(
            String authorization,
            String amzDate,
            String contentSha256,
            String signedHeaders,
            String canonicalRequest,
            String stringToSign
    ) {
    }

    public SignedRequest sign(
            String httpMethod,
            URI uri,
            String region,
            String accessKey,
            String secretKey,
            byte[] payload,
            Map<String, String> extraHeaders,
            Instant timestamp) {
        Objects.requireNonNull(httpMethod, "httpMethod");
        Objects.requireNonNull(uri, "uri");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(accessKey, "accessKey");
        Objects.requireNonNull(secretKey, "secretKey");

        Instant ts = timestamp == null ? Instant.now() : timestamp;
        String method = httpMethod.trim().toUpperCase(Locale.ROOT);
        String amzDate = AMZ_DATE_FORMATTER.format(ts);
        String dateStamp = DATE_STAMP_FORMATTER.format(ts);
        String payloadSha256 = sha256Hex(payload == null ? new byte[0] : payload);

        TreeMap<String, String> canonicalHeaderMap = new TreeMap<>();
        canonicalHeaderMap.put("host", formatHostHeader(uri));
        canonicalHeaderMap.put(HEADER_AMZ_CONTENT_SHA256, payloadSha256);
        canonicalHeaderMap.put(HEADER_AMZ_DATE, amzDate);
        if (extraHeaders != null) {
            for (Map.Entry<String, String> entry : extraHeaders.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null && !entry.getValue().isBlank()) {
                    canonicalHeaderMap.put(
                            entry.getKey().trim().toLowerCase(Locale.ROOT),
                            normalizeHeaderValue(entry.getValue()));
                }
            }
        }

        StringBuilder canonicalHeaders = new StringBuilder();
        for (Map.Entry<String, String> entry : canonicalHeaderMap.entrySet()) {
            canonicalHeaders.append(entry.getKey()).append(':').append(entry.getValue()).append('\n');
        }
        String signedHeaders = String.join(";", canonicalHeaderMap.keySet());

        String canonicalUri = canonicalizePath(uri.getRawPath());
        String canonicalQuery = canonicalizeQuery(uri.getRawQuery());

        String canonicalRequest = method + "\n"
                + canonicalUri + "\n"
                + canonicalQuery + "\n"
                + canonicalHeaders + "\n"
                + signedHeaders + "\n"
                + payloadSha256;

        String credentialScope = dateStamp + "/" + region + "/" + SERVICE_S3 + "/aws4_request";
        String stringToSign = ALGORITHM + "\n"
                + amzDate + "\n"
                + credentialScope + "\n"
                + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));

        byte[] signingKey = deriveSigningKey(secretKey, dateStamp, region, SERVICE_S3);
        String signature = toHex(hmacSha256(signingKey, stringToSign.getBytes(StandardCharsets.UTF_8)));

        String authorization = ALGORITHM
                + " Credential=" + accessKey + "/" + credentialScope
                + ", SignedHeaders=" + signedHeaders
                + ", Signature=" + signature;

        return new SignedRequest(authorization, amzDate, payloadSha256, signedHeaders, canonicalRequest, stringToSign);
    }

    private static byte[] deriveSigningKey(String secretKey, String dateStamp, String region, String service) {
        byte[] kSecret = ("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8);
        byte[] kDate = hmacSha256(kSecret, dateStamp.getBytes(StandardCharsets.UTF_8));
        byte[] kRegion = hmacSha256(kDate, region.getBytes(StandardCharsets.UTF_8));
        byte[] kService = hmacSha256(kRegion, service.getBytes(StandardCharsets.UTF_8));
        return hmacSha256(kService, "aws4_request".getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] hmacSha256(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", ex);
        }
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return toHex(md.digest(data));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static String formatHostHeader(URI uri) {
        String host = uri.getHost();
        int port = uri.getPort();
        boolean defaultPort = port == -1
                || ("http".equalsIgnoreCase(uri.getScheme()) && port == 80)
                || ("https".equalsIgnoreCase(uri.getScheme()) && port == 443);
        return defaultPort ? host : host + ":" + port;
    }

    private static String normalizeHeaderValue(String raw) {
        return raw.trim().replaceAll("\\s+", " ");
    }

    private static String canonicalizePath(String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) {
            return "/";
        }
        String[] segments = rawPath.split("/", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) {
                sb.append('/');
            }
            sb.append(uriEncode(segments[i]));
        }
        return sb.toString();
    }

    private static String canonicalizeQuery(String rawQuery) {
        if (rawQuery == null || rawQuery.isEmpty()) {
            return "";
        }
        String[] pairs = rawQuery.split("&");
        List<String[]> encodedPairs = new ArrayList<>(pairs.length);
        for (String pair : pairs) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String name = eq >= 0 ? pair.substring(0, eq) : pair;
            String value = eq >= 0 ? pair.substring(eq + 1) : "";
            encodedPairs.add(new String[]{uriEncode(name), uriEncode(value)});
        }
        encodedPairs.sort(Comparator.comparing((String[] p) -> p[0]).thenComparing(p -> p[1]));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < encodedPairs.size(); i++) {
            if (i > 0) {
                sb.append('&');
            }
            sb.append(encodedPairs.get(i)[0]).append('=').append(encodedPairs.get(i)[1]);
        }
        return sb.toString();
    }

    private static String uriEncode(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder(bytes.length);
        for (byte b : bytes) {
            int ch = b & 0xFF;
            if ((ch >= 'A' && ch <= 'Z')
                    || (ch >= 'a' && ch <= 'z')
                    || (ch >= '0' && ch <= '9')
                    || ch == '_' || ch == '-' || ch == '~' || ch == '.') {
                sb.append((char) ch);
            } else {
                sb.append('%');
                sb.append(Character.toUpperCase(Character.forDigit((ch >>> 4) & 0xF, 16)));
                sb.append(Character.toUpperCase(Character.forDigit(ch & 0xF, 16)));
            }
        }
        return sb.toString();
    }
}
