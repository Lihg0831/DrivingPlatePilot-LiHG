package com.jiakao.ydt.storage;

import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MediaFileValidatorAndSignerTest {

    private static final byte[] SAMPLE_JPEG = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10};
    private static final byte[] SAMPLE_PNG = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x64, 0x00, 0x00, 0x00, 0x32
    };
    private static final byte[] SAMPLE_WEBP = new byte[]{
            'R', 'I', 'F', 'F', 0x24, 0x00, 0x00, 0x00, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' '
    };
    private static final byte[] SAMPLE_GIF = "GIF89a\u0001\u0000\u0001\u0000".getBytes(StandardCharsets.ISO_8859_1);
    private static final byte[] SAMPLE_WEBM = new byte[]{0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, 0x01, 0x02};
    private static final byte[] SAMPLE_OGG = new byte[]{'O', 'g', 'g', 'S', 0x00, 0x02};
    private static final byte[] SAMPLE_MP4 = new byte[]{0x00, 0x00, 0x00, 0x18, 'f', 't', 'y', 'p', 'M', '4', 'A', ' '};
    private static final byte[] SAMPLE_MP3_ID3 = new byte[]{'I', 'D', '3', 0x03, 0x00, 0x00};
    private static final byte[] SAMPLE_MP3_SYNC = new byte[]{(byte) 0xFF, (byte) 0xFB, (byte) 0x90, 0x64};
    private static final byte[] SAMPLE_WAV = new byte[]{'R', 'I', 'F', 'F', 0x24, 0x00, 0x00, 0x00, 'W', 'A', 'V', 'E', 'f', 'm', 't', ' '};

    private final MediaFileValidator validator = new MediaFileValidator();

    @Test
    void detectsAllAllowedImageAndAudioMagicBytes() {
        assertThat(validator.detectMediaType(SAMPLE_JPEG).mimeType()).isEqualTo("image/jpeg");
        assertThat(validator.detectMediaType(SAMPLE_PNG).mimeType()).isEqualTo("image/png");
        assertThat(validator.detectMediaType(SAMPLE_WEBP).mimeType()).isEqualTo("image/webp");
        assertThat(validator.detectMediaType(SAMPLE_GIF).mimeType()).isEqualTo("image/gif");

        assertThat(validator.detectMediaType(SAMPLE_WEBM).mimeType()).isEqualTo("audio/webm");
        assertThat(validator.detectMediaType(SAMPLE_OGG).mimeType()).isEqualTo("audio/ogg");
        assertThat(validator.detectMediaType(SAMPLE_MP4).mimeType()).isEqualTo("audio/mp4");
        assertThat(validator.detectMediaType(SAMPLE_MP3_ID3).mimeType()).isEqualTo("audio/mpeg");
        assertThat(validator.detectMediaType(SAMPLE_MP3_SYNC).mimeType()).isEqualTo("audio/mpeg");
        assertThat(validator.detectMediaType(SAMPLE_WAV).mimeType()).isEqualTo("audio/wav");

        // PNG header extracts dimensions without AWT
        MediaFileValidator.ValidatedMedia pngValidated = validator.validate(
                MediaFileValidator.SCOPE_AVATAR, SAMPLE_PNG, "avatar.png", Roles.STUDENT, false, null);
        assertThat(pngValidated.width()).isEqualTo(100);
        assertThat(pngValidated.height()).isEqualTo(50);
        assertThat(pngValidated.sha256()).hasSize(64);
    }

    @Test
    void rejectsDisguisedSvgHtmlXmlZipAndUnknownPayloads() {
        byte[][] dangerousPayloads = {
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8),
                "<?xml version=\"1.0\"?><svg/>".getBytes(StandardCharsets.UTF_8),
                "<!DOCTYPE html><html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8),
                new byte[]{'P', 'K', 0x03, 0x04, 0x14, 0x00},
                "plain text disguised as png".getBytes(StandardCharsets.UTF_8)
        };

        for (byte[] payload : dangerousPayloads) {
            assertThatThrownBy(() -> validator.validate(
                    MediaFileValidator.SCOPE_AVATAR, payload, "fake.png", Roles.STUDENT, false, null))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));
        }
    }

    @Test
    void enforcesRoleScopeTypeSizeAndDurationMatrix() {
        // AVATAR: GIF forbidden, >2MB forbidden, GUEST forbidden
        assertThatThrownBy(() -> validator.validate(
                MediaFileValidator.SCOPE_AVATAR, SAMPLE_GIF, "a.gif", Roles.STUDENT, false, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));

        byte[] over2MbPng = new byte[2 * 1024 * 1024 + 1];
        System.arraycopy(SAMPLE_PNG, 0, over2MbPng, 0, SAMPLE_PNG.length);
        assertThatThrownBy(() -> validator.validate(
                MediaFileValidator.SCOPE_AVATAR, over2MbPng, "big.png", Roles.STUDENT, false, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));

        assertThatThrownBy(() -> validator.validate(
                MediaFileValidator.SCOPE_AVATAR, SAMPLE_PNG, "a.png", "GUEST", true, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        // APPEAL_EVIDENCE: SCHOOL/ADMIN only
        assertThat(validator.validate(
                MediaFileValidator.SCOPE_APPEAL_EVIDENCE, SAMPLE_JPEG, "ev.jpg", Roles.SCHOOL, false, null)
                .visibility()).isEqualTo(MediaFileValidator.VISIBILITY_PRIVATE);
        assertThatThrownBy(() -> validator.validate(
                MediaFileValidator.SCOPE_APPEAL_EVIDENCE, SAMPLE_JPEG, "ev.jpg", Roles.STUDENT, false, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        // QUESTION_IMAGE: ADMIN only (GIF allowed)
        assertThat(validator.validate(
                MediaFileValidator.SCOPE_QUESTION_IMAGE, SAMPLE_GIF, "q.gif", Roles.ADMIN, false, null)
                .visibility()).isEqualTo(MediaFileValidator.VISIBILITY_PUBLIC);
        assertThatThrownBy(() -> validator.validate(
                MediaFileValidator.SCOPE_QUESTION_IMAGE, SAMPLE_PNG, "q.png", Roles.SCHOOL, false, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));

        // CHAT_MEDIA: GUEST image <= 3MB allowed, GUEST audio forbidden, logged-in audio requires 1..60s
        assertThat(validator.validate(
                MediaFileValidator.SCOPE_CHAT_MEDIA, SAMPLE_PNG, "c.png", "GUEST", true, null)
                .category()).isEqualTo(MediaFileValidator.CATEGORY_IMAGE);
        assertThatThrownBy(() -> validator.validate(
                MediaFileValidator.SCOPE_CHAT_MEDIA, SAMPLE_WEBM, "v.webm", "GUEST", true, 10))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(403));
        assertThatThrownBy(() -> validator.validate(
                MediaFileValidator.SCOPE_CHAT_MEDIA, SAMPLE_WEBM, "v.webm", Roles.STUDENT, false, 61))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(400));
        assertThat(validator.validate(
                MediaFileValidator.SCOPE_CHAT_MEDIA, SAMPLE_WEBM, "v.webm", Roles.STUDENT, false, 15)
                .durationSec()).isEqualTo(15);
    }

    @Test
    void hmacSignerValidatesPrivateUrlsMsgIdBindingExpiryAndOnboardingBindToken() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-29T10:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };

        MediaUrlSigner signer = new MediaUrlSigner(
                "unit-test-signing-secret-at-least-32-bytes-long-012345",
                900L,
                7200L,
                mutableClock);

        assertThat(signer.buildPublicUrl(42L)).isEqualTo("/api/files/public/42");

        // Standard private URL
        String url = signer.signPrivateUrl(42L);
        assertThat(url).startsWith("/api/files/private/42?exp=");
        long exp = Long.parseLong(url.split("exp=")[1].split("&")[0]);
        String sig = url.split("sig=")[1];
        assertThat(signer.verifyPrivateSignature(42L, null, exp, sig)).isTrue();
        assertThat(signer.verifyPrivateSignature(43L, null, exp, sig)).isFalse();
        assertThat(signer.verifyPrivateSignature(42L, 999L, exp, sig)).isFalse();
        assertThat(signer.verifyPrivateSignature(42L, null, exp, sig + "tamper")).isFalse();

        // msgId-bound private URL
        String msgUrl = signer.signPrivateUrl(42L, 777L);
        assertThat(msgUrl).contains("msgId=777");
        long msgExp = Long.parseLong(msgUrl.split("exp=")[1].split("&")[0]);
        String msgSig = msgUrl.split("sig=")[1];
        assertThat(signer.verifyPrivateSignature(42L, 777L, msgExp, msgSig)).isTrue();
        assertThat(signer.verifyPrivateSignature(42L, 778L, msgExp, msgSig)).isFalse();
        assertThat(signer.verifyPrivateSignature(42L, null, msgExp, msgSig)).isFalse();

        // Onboarding one-time bindToken
        LocalDateTime bindExp = LocalDateTime.ofInstant(now.get().plusSeconds(7200), ZoneOffset.UTC);
        String bindToken = signer.generateOnboardingBindToken(88L, "qualification_doc/2026/12/29/a.png",
                MediaFileValidator.SCOPE_QUALIFICATION_DOC, bindExp);
        assertThat(signer.verifyOnboardingBindToken(88L, "qualification_doc/2026/12/29/a.png",
                MediaFileValidator.SCOPE_QUALIFICATION_DOC, bindExp, bindToken)).isTrue();
        assertThat(signer.verifyOnboardingBindToken(89L, "qualification_doc/2026/12/29/a.png",
                MediaFileValidator.SCOPE_QUALIFICATION_DOC, bindExp, bindToken)).isFalse();
        assertThat(signer.verifyOnboardingBindToken(88L, "qualification_doc/2026/12/29/a.png",
                MediaFileValidator.SCOPE_QUALIFICATION_DOC, bindExp, "bad-token")).isFalse();

        // Expiry check (advance 901 seconds -> private URL expired, bindToken still valid)
        now.set(now.get().plus(Duration.ofSeconds(901)));
        assertThat(signer.verifyPrivateSignature(42L, null, exp, sig)).isFalse();
        assertThat(signer.verifyOnboardingBindToken(88L, "qualification_doc/2026/12/29/a.png",
                MediaFileValidator.SCOPE_QUALIFICATION_DOC, bindExp, bindToken)).isTrue();

        // Advance past bindToken TTL -> bindToken expired
        now.set(now.get().plus(Duration.ofSeconds(7000)));
        assertThat(signer.verifyOnboardingBindToken(88L, "qualification_doc/2026/12/29/a.png",
                MediaFileValidator.SCOPE_QUALIFICATION_DOC, bindExp, bindToken)).isFalse();
    }
}
