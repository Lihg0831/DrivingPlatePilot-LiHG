package com.jiakao.ydt.storage;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Base64;

/**
 * 媒体短时 HMAC-SHA256 签名器与匿名入驻一次性 {@code bindToken} 签发验签器（包 2 §3.2）。
 * 严禁 JWT 进 URL；验签全部采用 {@link MessageDigest#isEqual(byte[], byte[])} 恒定时间比对。
 */
@Component
public class MediaUrlSigner {

    private static final long DEFAULT_SIGNED_URL_TTL_SECONDS = 900L;
    private static final long DEFAULT_ONBOARDING_BIND_TTL_SECONDS = 7200L;

    private final byte[] secretBytes;
    private final long signedUrlTtlSeconds;
    private final long onboardingBindTtlSeconds;
    private final Clock clock;

    @Autowired
    public MediaUrlSigner(
            StorageProperties storageProperties,
            @Value("${jwt.secret:}") String jwtSecret) {
        this(
                resolveSecret(storageProperties, jwtSecret),
                storageProperties == null ? DEFAULT_SIGNED_URL_TTL_SECONDS : storageProperties.getSignedUrlTtlSeconds(),
                storageProperties == null ? DEFAULT_ONBOARDING_BIND_TTL_SECONDS : storageProperties.getOnboardingBindTtlSeconds(),
                Clock.systemDefaultZone()
        );
    }

    public MediaUrlSigner(String secret, long signedUrlTtlSeconds, long onboardingBindTtlSeconds, Clock clock) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("对象存储签名密钥未配置（请设置 app.storage.url-signing-secret 或 jwt.secret）");
        }
        this.secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        this.signedUrlTtlSeconds = signedUrlTtlSeconds > 0 ? signedUrlTtlSeconds : DEFAULT_SIGNED_URL_TTL_SECONDS;
        this.onboardingBindTtlSeconds = onboardingBindTtlSeconds > 0 ? onboardingBindTtlSeconds : DEFAULT_ONBOARDING_BIND_TTL_SECONDS;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
    }

    public String buildPublicUrl(Long fileId) {
        if (fileId == null) {
            return null;
        }
        return "/api/files/public/" + fileId;
    }

    public String signPrivateUrl(Long fileId) {
        return signPrivateUrl(fileId, null);
    }

    public String signPrivateUrl(Long fileId, Long msgId) {
        return signPrivateUrl(fileId, msgId, signedUrlTtlSeconds);
    }

    public String signPrivateUrl(Long fileId, Long msgId, long ttlSeconds) {
        if (fileId == null) {
            return null;
        }
        long effectiveTtl = ttlSeconds > 0 ? ttlSeconds : signedUrlTtlSeconds;
        long exp = clock.instant().getEpochSecond() + effectiveTtl;
        String sig = hmacBase64Url(buildPrivatePayload(fileId, msgId, exp));
        if (msgId == null) {
            return "/api/files/private/" + fileId + "?exp=" + exp + "&sig=" + sig;
        }
        return "/api/files/private/" + fileId + "?exp=" + exp + "&msgId=" + msgId + "&sig=" + sig;
    }

    public boolean verifyPrivateSignature(Long fileId, Long msgId, long exp, String sig) {
        if (fileId == null || sig == null || sig.isBlank()) {
            return false;
        }
        if (exp < clock.instant().getEpochSecond()) {
            return false;
        }
        String expected = hmacBase64Url(buildPrivatePayload(fileId, msgId, exp));
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                sig.getBytes(StandardCharsets.UTF_8));
    }

    public String generateOnboardingBindToken(Long fileId, String objectKey, String bizScope, LocalDateTime expiresAt) {
        if (fileId == null || objectKey == null || objectKey.isBlank() || bizScope == null || expiresAt == null) {
            throw new IllegalArgumentException("生成绑定凭证参数不完整");
        }
        return hmacBase64Url(buildOnboardingBindPayload(fileId, objectKey, bizScope, expiresAt));
    }

    public boolean verifyOnboardingBindToken(
            Long fileId,
            String objectKey,
            String bizScope,
            LocalDateTime expiresAt,
            String bindToken) {
        if (fileId == null || objectKey == null || objectKey.isBlank()
                || bizScope == null || expiresAt == null
                || bindToken == null || bindToken.isBlank()) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
        LocalDateTime expSec = expiresAt.truncatedTo(ChronoUnit.SECONDS);
        if (!expSec.isAfter(now)) {
            return false;
        }
        String expected = hmacBase64Url(buildOnboardingBindPayload(fileId, objectKey, bizScope, expSec));
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                bindToken.getBytes(StandardCharsets.UTF_8));
    }

    public long getSignedUrlTtlSeconds() {
        return signedUrlTtlSeconds;
    }

    public long getOnboardingBindTtlSeconds() {
        return onboardingBindTtlSeconds;
    }

    private static String buildPrivatePayload(Long fileId, Long msgId, long exp) {
        if (msgId == null) {
            return "PRIVATE:" + fileId + ":" + exp;
        }
        return "PRIVATE:" + fileId + ":MSG:" + msgId + ":" + exp;
    }

    private static String buildOnboardingBindPayload(Long fileId, String objectKey, String bizScope, LocalDateTime expiresAt) {
        return "BIND:" + fileId + ":" + objectKey + ":" + bizScope + ":" + expiresAt.truncatedTo(ChronoUnit.SECONDS);
    }

    private String hmacBase64Url(String canonicalPayload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secretBytes, "HmacSHA256"));
            byte[] digest = mac.doFinal(canonicalPayload.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 unavailable", ex);
        }
    }

    private static String resolveSecret(StorageProperties storageProperties, String jwtSecret) {
        if (storageProperties != null
                && storageProperties.getUrlSigningSecret() != null
                && !storageProperties.getUrlSigningSecret().isBlank()) {
            return storageProperties.getUrlSigningSecret().trim();
        }
        if (jwtSecret != null && !jwtSecret.isBlank()) {
            return jwtSecret.trim();
        }
        return "";
    }
}
