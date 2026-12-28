package com.jiakao.ydt.security.state;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class SecurityStateStoreTest {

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
    void localPutGetDeleteAndTtlExpiryWorkDeterministically() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-28T12:00:00Z"));
        SecurityStateStore store = new SecurityStateStore(null, clock, 128);

        store.put("sec:captcha:1", "42", Duration.ofSeconds(60));
        assertThat(store.get("sec:captcha:1")).contains("42");

        clock.advance(Duration.ofSeconds(59));
        assertThat(store.get("sec:captcha:1")).contains("42");

        clock.advance(Duration.ofSeconds(1));
        assertThat(store.get("sec:captcha:1")).isEmpty();

        store.put("sec:lock:u1", "1", Duration.ofMinutes(15));
        assertThat(store.get("sec:lock:u1")).contains("1");
        store.delete("sec:lock:u1");
        assertThat(store.get("sec:lock:u1")).isEmpty();
    }

    @Test
    void consumeOnceReturnsValueOnlyOnceAndExpiresCleanly() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-28T12:00:00Z"));
        SecurityStateStore store = new SecurityStateStore(null, clock, 128);

        store.put("sec:captcha:once", "12", Duration.ofSeconds(180));
        assertThat(store.consumeOnce("sec:captcha:once")).contains("12");
        assertThat(store.consumeOnce("sec:captcha:once")).isEmpty();
        assertThat(store.get("sec:captcha:once")).isEmpty();

        store.put("sec:captcha:expired", "99", Duration.ofSeconds(10));
        clock.advance(Duration.ofSeconds(11));
        assertThat(store.consumeOnce("sec:captcha:expired")).isEmpty();
    }

    @Test
    void incrementWithWindowGetCountAndDeleteFollowFixedWindow() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-28T12:00:00Z"));
        SecurityStateStore store = new SecurityStateStore(null, clock, 128);

        assertThat(store.getCount("sec:login:u1")).isZero();
        assertThat(store.incrementWithWindow("sec:login:u1", Duration.ofMinutes(15))).isEqualTo(1L);
        assertThat(store.incrementWithWindow("sec:login:u1", Duration.ofMinutes(15))).isEqualTo(2L);
        assertThat(store.getCount("sec:login:u1")).isEqualTo(2L);

        clock.advance(Duration.ofMinutes(14));
        assertThat(store.incrementWithWindow("sec:login:u1", Duration.ofMinutes(15))).isEqualTo(3L);

        clock.advance(Duration.ofMinutes(1));
        assertThat(store.getCount("sec:login:u1")).isZero();
        assertThat(store.incrementWithWindow("sec:login:u1", Duration.ofMinutes(15))).isEqualTo(1L);

        store.delete("sec:login:u1");
        assertThat(store.getCount("sec:login:u1")).isZero();
    }

    @Test
    void localStorageEnforcesBoundedCapacityByEvictingOldestEntries() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-28T12:00:00Z"));
        SecurityStateStore store = new SecurityStateStore(null, clock, 3);

        store.put("k1", "v1", Duration.ofSeconds(10));
        store.put("k2", "v2", Duration.ofSeconds(20));
        store.put("k3", "v3", Duration.ofSeconds(30));
        store.put("k4", "v4", Duration.ofSeconds(40));

        assertThat(store.localSize()).isLessThanOrEqualTo(3);
        assertThat(store.get("k1")).isEmpty();
        assertThat(store.get("k4")).contains("v4");
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisOperationsAreUsedWhenHealthyAndFallBackWithCooldownWhenUnavailable() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-28T12:00:00Z"));
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.getAndDelete("sec:c1")).thenReturn("7");
        when(ops.increment("sec:cnt")).thenReturn(1L, 2L);
        when(ops.get("sec:cnt")).thenReturn("2");

        SecurityStateStore store = new SecurityStateStore(redis, clock, 128);
        store.put("sec:c1", "7", Duration.ofSeconds(180));
        verify(ops).set("sec:c1", "7", Duration.ofSeconds(180));
        assertThat(store.consumeOnce("sec:c1")).contains("7");

        assertThat(store.incrementWithWindow("sec:cnt", Duration.ofMinutes(5))).isEqualTo(1L);
        verify(redis).expire("sec:cnt", Duration.ofMinutes(5));
        assertThat(store.incrementWithWindow("sec:cnt", Duration.ofMinutes(5))).isEqualTo(2L);
        assertThat(store.getCount("sec:cnt")).isEqualTo(2L);

        // Simulate Redis outage: should gracefully fall back to local and enter cooldown
        doThrow(new RuntimeException("Redis down")).when(ops).set(anyString(), anyString(), any(Duration.class));
        store.put("sec:fallback", "ok", Duration.ofSeconds(60));
        assertThat(store.get("sec:fallback")).contains("ok");

        // During 30s cooldown Redis should not be hammered again
        reset(ops);
        assertThat(store.consumeOnce("sec:fallback")).contains("ok");
        verifyNoInteractions(ops);

        // After 30s cooldown Redis is retried
        clock.advance(Duration.ofSeconds(31));
        when(ops.get("sec:after")).thenReturn("back");
        assertThat(store.get("sec:after")).contains("back");
    }
}
