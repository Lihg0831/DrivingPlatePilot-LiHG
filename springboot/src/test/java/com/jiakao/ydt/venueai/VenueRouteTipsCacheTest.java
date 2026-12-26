package com.jiakao.ydt.venueai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.venueai.config.VenueTipsProperties;
import com.jiakao.ydt.venueai.dto.VenueRouteTipsVO;
import com.jiakao.ydt.venueai.service.VenueRouteTipsCache;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VenueRouteTipsCacheTest {

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void usesIndependentRedisKeyWithTtlAndSingleKeyDeleteWhenRedisHealthy() {
        VenueTipsProperties props = new VenueTipsProperties();
        props.setCacheTtlSeconds(21600);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);

        AtomicReference<String> storedJson = new AtomicReference<>();
        when(valueOps.get("ydt:ai:venue-tips:v1:12")).thenAnswer(inv -> storedJson.get());
        org.mockito.Mockito.doAnswer(inv -> {
            storedJson.set(inv.getArgument(1));
            return null;
        }).when(valueOps).set(eq("ydt:ai:venue-tips:v1:12"), anyString(), eq(Duration.ofSeconds(21600)));

        VenueRouteTipsCache cache = new VenueRouteTipsCache(props, redis, objectMapper, Clock.systemUTC());
        VenueRouteTipsVO sample = sampleVo(12L, 7L);

        cache.put(12L, "hash-abc", sample);
        assertThat(cache.get(12L, "hash-abc")).isPresent();
        assertThat(cache.get(12L, "hash-changed")).isEmpty();

        cache.evictByRouteId(12L);
        verify(redis).delete("ydt:ai:venue-tips:v1:12");
    }

    @Test
    void opens30SecondCircuitBreakerWhenRedisThrowsAndFallsBackToLocalLru() {
        VenueTipsProperties props = new VenueTipsProperties();
        props.setMaxCacheEntries(2);
        props.setCacheTtlSeconds(3600);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenThrow(new RuntimeException("Redis down"));

        MutableClock clock = new MutableClock(Instant.parse("2026-12-26T10:00:00Z"));
        VenueRouteTipsCache cache = new VenueRouteTipsCache(props, redis, objectMapper, clock);

        // First get trips Redis circuit breaker
        assertThat(cache.get(1L, "h1")).isEmpty();
        assertThat(cache.isRedisTemporarilyUnavailable()).isTrue();

        // Subsequent put & get within 30s skip Redis entirely and serve from local LRU
        cache.put(1L, "h1", sampleVo(1L, 10L));
        cache.put(2L, "h2", sampleVo(2L, 10L));
        assertThat(cache.get(1L, "h1")).isPresent();
        // Adding 3rd evicts LRU (route 2 since route 1 was just accessed)
        cache.put(3L, "h3", sampleVo(3L, 10L));
        assertThat(cache.get(2L, "h2")).isEmpty();
        assertThat(cache.get(3L, "h3")).isPresent();
        verify(valueOps, times(1)).get(anyString());

        // Venue eviction clears remaining local entries for venue 10
        cache.evictByVenueId(10L, List.of());
        assertThat(cache.get(1L, "h1")).isEmpty();
        assertThat(cache.get(3L, "h3")).isEmpty();

        // After 30s circuit closes and retries Redis
        clock.advanceSeconds(31);
        assertThat(cache.isRedisTemporarilyUnavailable()).isFalse();
        cache.get(1L, "h1");
        verify(valueOps, times(2)).get(anyString());
    }

    @Test
    void successfulRedisPutClearsStaleLocalFallbackEntryForSameRoute() {
        VenueTipsProperties props = new VenueTipsProperties();
        props.setCacheTtlSeconds(3600);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);

        // First simulate Redis down -> write lands in local cache
        when(valueOps.get(anyString())).thenThrow(new RuntimeException("Redis down"));
        MutableClock clock = new MutableClock(Instant.parse("2026-12-26T10:00:00Z"));
        VenueRouteTipsCache cache = new VenueRouteTipsCache(props, redis, objectMapper, clock);
        cache.get(12L, "same-hash");
        VenueRouteTipsVO oldLocal = new VenueRouteTipsVO(
                12L, 7L, "东城考场", "科三1号线", "SUBJECT3", "旧本地缓存",
                List.of(), List.of(), List.of(), "FALLBACK", false, 0, LocalDateTime.of(2026, 12, 26, 10, 0));
        cache.put(12L, "same-hash", oldLocal);
        assertThat(cache.get(12L, "same-hash")).isPresent();

        // Redis recovers -> put succeeds in Redis AND clears stale local entry
        clock.advanceSeconds(31);
        org.mockito.Mockito.reset(valueOps);
        when(valueOps.get("ydt:ai:venue-tips:v1:12")).thenReturn(null);
        cache.put(12L, "same-hash", sampleVo(12L, 7L));

        // If Redis subsequently misses/expires, stale local fallback entry must NOT resurface
        assertThat(cache.get(12L, "same-hash")).isEmpty();
    }

    private static VenueRouteTipsVO sampleVo(Long routeId, Long venueId) {
        return new VenueRouteTipsVO(
                routeId, venueId, "东城考场", "科三 1 号线", "SUBJECT3",
                "摘要", List.of(), List.of("检查安全带"), List.of(),
                "LLM", false, 0, LocalDateTime.of(2026, 12, 26, 18, 0));
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void advanceSeconds(long seconds) {
            current.updateAndGet(t -> t.plusSeconds(seconds));
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
