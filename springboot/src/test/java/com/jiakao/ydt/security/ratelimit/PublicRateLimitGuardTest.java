package com.jiakao.ydt.security.ratelimit;

import com.jiakao.ydt.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublicRateLimitGuardTest {

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now;

        private MutableClock(Instant initial) {
            this.now = new AtomicReference<>(initial);
        }

        void advance(Duration delta) {
            now.updateAndGet(t -> t.plus(delta));
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }

    @Test
    void enforcesAllConfiguredPublicEndpointLimitsAndResetsAfterWindow() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-28T12:00:00Z"));
        InMemoryRateLimitCounterStore store = new InMemoryRateLimitCounterStore(clock, 1000);
        PublicRateLimitProperties props = new PublicRateLimitProperties();
        PublicRateLimitGuard guard = new PublicRateLimitGuard(store, props);

        // Login: 30 / min
        for (int i = 0; i < 30; i++) {
            assertThatCode(() -> guard.checkLoginByIp("203.0.113.10")).doesNotThrowAnyException();
        }
        assertThatThrownBy(() -> guard.checkLoginByIp("203.0.113.10"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        // Different IP is unaffected
        assertThatCode(() -> guard.checkLoginByIp("203.0.113.11")).doesNotThrowAnyException();

        // Register: 10 / 10 min
        for (int i = 0; i < 10; i++) {
            guard.checkRegisterByIp("203.0.113.20");
        }
        assertThatThrownBy(() -> guard.checkRegisterByIp("203.0.113.20"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        // Captcha: 30 / min
        for (int i = 0; i < 30; i++) {
            guard.checkCaptchaByIp("203.0.113.30");
        }
        assertThatThrownBy(() -> guard.checkCaptchaByIp("203.0.113.30"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        // Refresh: 30 / min
        for (int i = 0; i < 30; i++) {
            guard.checkRefreshByIp("203.0.113.40");
        }
        assertThatThrownBy(() -> guard.checkRefreshByIp("203.0.113.40"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        // Guest chat: 20 / min
        for (int i = 0; i < 20; i++) {
            guard.checkGuestChatByIp("203.0.113.50");
        }
        assertThatThrownBy(() -> guard.checkGuestChatByIp("203.0.113.50"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        // Feedback submit: 10 / 10 min per user
        for (int i = 0; i < 10; i++) {
            guard.checkFeedbackSubmit(901L);
        }
        assertThatThrownBy(() -> guard.checkFeedbackSubmit(901L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        // Advance 61 seconds -> 1-min windows reset, 10-min windows still active
        clock.advance(Duration.ofSeconds(61));
        assertThatCode(() -> guard.checkLoginByIp("203.0.113.10")).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.checkRegisterByIp("203.0.113.20"))
                .isInstanceOf(BusinessException.class);

        // Advance 10 more minutes -> 10-min windows reset
        clock.advance(Duration.ofMinutes(10));
        assertThatCode(() -> guard.checkRegisterByIp("203.0.113.20")).doesNotThrowAnyException();
        assertThatCode(() -> guard.checkFeedbackSubmit(901L)).doesNotThrowAnyException();
    }

    @Test
    void passwordResetCodeEnforcesEmailCooldownAndHourlyIpQuota() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-28T12:00:00Z"));
        InMemoryRateLimitCounterStore store = new InMemoryRateLimitCounterStore(clock, 1000);
        PublicRateLimitGuard guard = new PublicRateLimitGuard(store, new PublicRateLimitProperties());

        // Same email (case-insensitive) blocked within 60 seconds
        guard.checkPasswordResetCode("198.51.100.1", "User@QQ.COM");
        assertThatThrownBy(() -> guard.checkPasswordResetCode("198.51.100.2", "user@qq.com"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("60")
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        // Rotating 9 more distinct emails on same IP reaches 10/hour quota
        for (int i = 1; i <= 9; i++) {
            guard.checkPasswordResetCode("198.51.100.1", "u" + i + "@qq.com");
        }
        assertThatThrownBy(() -> guard.checkPasswordResetCode("198.51.100.1", "u10@qq.com"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        // After 61s the first email cooldown clears on another IP
        clock.advance(Duration.ofSeconds(61));
        assertThatCode(() -> guard.checkPasswordResetCode("198.51.100.9", "user@qq.com"))
                .doesNotThrowAnyException();
    }

    @Test
    void resolvesClientIpUsingTrustedProxySemanticsAndSupportsDisableSwitch() {
        InMemoryRateLimitCounterStore store = new InMemoryRateLimitCounterStore();
        PublicRateLimitProperties props = new PublicRateLimitProperties();
        PublicRateLimitGuard guard = new PublicRateLimitGuard(store, props);

        MockHttpServletRequest behindNginx = new MockHttpServletRequest();
        behindNginx.setRemoteAddr("127.0.0.1");
        behindNginx.addHeader("X-Forwarded-For", "198.51.100.88, 10.0.0.1");
        assertThat(guard.resolveClientIp(behindNginx)).isEqualTo("198.51.100.88");

        MockHttpServletRequest directSpoof = new MockHttpServletRequest();
        directSpoof.setRemoteAddr("203.0.113.99");
        directSpoof.addHeader("X-Forwarded-For", "1.2.3.4");
        assertThat(guard.resolveClientIp(directSpoof)).isEqualTo("203.0.113.99");

        // Disabled switch bypasses limits
        props.setEnabled(false);
        for (int i = 0; i < 50; i++) {
            assertThatCode(() -> guard.checkLogin(directSpoof)).doesNotThrowAnyException();
        }
    }

    @Test
    void enforcesFileUploadAndOnboardingUploadQuotasForUsersGuestsAndIps() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-29T12:00:00Z"));
        InMemoryRateLimitCounterStore store = new InMemoryRateLimitCounterStore(clock, 1000);
        PublicRateLimitProperties props = new PublicRateLimitProperties();
        PublicRateLimitGuard guard = new PublicRateLimitGuard(store, props);

        // Authenticated user upload: 20 / min
        for (int i = 0; i < 20; i++) {
            assertThatCode(() -> guard.checkFileUpload("USER:101", false)).doesNotThrowAnyException();
        }
        assertThatThrownBy(() -> guard.checkFileUpload("USER:101", false))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        // Guest upload: 5 / 10 min
        for (int i = 0; i < 5; i++) {
            assertThatCode(() -> guard.checkFileUpload("GUEST:501", true)).doesNotThrowAnyException();
        }
        assertThatThrownBy(() -> guard.checkFileUpload("GUEST:501", true))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        // Onboarding upload: 10 / 10 min per IP
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("198.51.100.77");
        for (int i = 0; i < 10; i++) {
            assertThatCode(() -> guard.checkOnboardingUpload(req)).doesNotThrowAnyException();
        }
        assertThatThrownBy(() -> guard.checkOnboardingUpload(req))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(429));

        // Advance 61s -> user 1-min quota resets, guest/onboarding 10-min quotas still active
        clock.advance(Duration.ofSeconds(61));
        assertThatCode(() -> guard.checkFileUpload("USER:101", false)).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.checkFileUpload("GUEST:501", true)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> guard.checkOnboardingUpload(req)).isInstanceOf(BusinessException.class);

        // Advance 10 more min -> guest/onboarding reset
        clock.advance(Duration.ofMinutes(10));
        assertThatCode(() -> guard.checkFileUpload("GUEST:501", true)).doesNotThrowAnyException();
        assertThatCode(() -> guard.checkOnboardingUpload(req)).doesNotThrowAnyException();
    }
}
