package com.jiakao.ydt.security.ratelimit;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 线程安全、有界容量的固定窗口内存限流存储实现。
 */
@Component
public class InMemoryRateLimitCounterStore implements RateLimitCounterStore {

    private static final int DEFAULT_MAX_ENTRIES = 10_000;

    private record WindowBucket(Instant startedAt, Instant expiresAt, int count) {
        boolean isExpired(Instant now) {
            return !now.isBefore(expiresAt);
        }
    }

    private final Clock clock;
    private final int maxEntries;
    private final ConcurrentHashMap<String, WindowBucket> buckets = new ConcurrentHashMap<>();

    public InMemoryRateLimitCounterStore() {
        this(Clock.systemUTC(), DEFAULT_MAX_ENTRIES);
    }

    InMemoryRateLimitCounterStore(Clock clock, int maxEntries) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.maxEntries = Math.max(1, maxEntries);
    }

    @Override
    public boolean tryAcquire(String key, int maxRequests, Duration window) {
        if (key == null || key.isBlank() || maxRequests <= 0) {
            return true;
        }
        Duration effectiveWindow = (window == null || window.toMillis() < 1_000L)
                ? Duration.ofSeconds(1)
                : window;
        Instant now = clock.instant();
        evictIfNeeded(now, key);
        boolean[] allowed = {false};
        buckets.compute(key, (ignored, current) -> {
            WindowBucket bucket = current;
            if (bucket == null || bucket.isExpired(now)) {
                bucket = new WindowBucket(now, now.plus(effectiveWindow), 0);
            }
            if (bucket.count() >= maxRequests) {
                allowed[0] = false;
                return bucket;
            }
            allowed[0] = true;
            return new WindowBucket(bucket.startedAt(), bucket.expiresAt(), bucket.count() + 1);
        });
        return allowed[0];
    }

    private void evictIfNeeded(Instant now, String incomingKey) {
        if (buckets.size() < maxEntries || buckets.containsKey(incomingKey)) {
            return;
        }
        buckets.entrySet().removeIf(entry -> entry.getValue().isExpired(now));
        if (buckets.size() < maxEntries) {
            return;
        }
        int toRemove = Math.max(1, buckets.size() - maxEntries + 1);
        buckets.entrySet().stream()
                .sorted(Comparator.comparing(e -> e.getValue().expiresAt()))
                .limit(toRemove)
                .map(Map.Entry::getKey)
                .toList()
                .forEach(buckets::remove);
    }
}
