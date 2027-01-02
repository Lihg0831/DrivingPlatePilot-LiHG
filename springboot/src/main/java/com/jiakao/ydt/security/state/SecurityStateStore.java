package com.jiakao.ydt.security.state;

import com.jiakao.ydt.config.StateRedisTemplateProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 统一安全瞬态状态存储（图形验证码、登录防爆破计数/锁定、邮箱重置码）：
 * Redis 可用时优先走 Redis TTL/原子自增，Redis 不可用或未启用时自动回退有界线程安全内存存储，
 * 并在故障后进入 30 秒冷却避免每次请求重复等待超时。
 */
@Slf4j
@Component
public class SecurityStateStore {

    private static final int DEFAULT_MAX_LOCAL_ENTRIES = 10_000;
    private static final long REDIS_RETRY_COOLDOWN_MS = 30_000L;

    public enum CompareConsumeResult {
        CONSUMED,
        MISMATCH,
        MISSING
    }

    private record Entry(String value, long expiresAtMillis) {
        boolean isExpired(long nowMillis) {
            return nowMillis >= expiresAtMillis;
        }
    }

    private final StringRedisTemplate redisTemplate;
    private final Clock clock;
    private final int maxLocalEntries;
    private final ConcurrentHashMap<String, Entry> localEntries = new ConcurrentHashMap<>();

    private volatile boolean redisTemporarilyUnavailable = false;
    private volatile long lastRedisFailureAtMillis = 0L;

    @Autowired
    public SecurityStateStore(
            ObjectProvider<StateRedisTemplateProvider> stateRedisProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        this(StateRedisTemplateProvider.resolve(stateRedisProvider, redisTemplateProvider),
                Clock.systemUTC(), DEFAULT_MAX_LOCAL_ENTRIES);
    }

    public SecurityStateStore(ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        this(redisTemplateProvider == null ? null : redisTemplateProvider.getIfAvailable(),
                Clock.systemUTC(), DEFAULT_MAX_LOCAL_ENTRIES);
    }

    public SecurityStateStore() {
        this(null, Clock.systemUTC(), DEFAULT_MAX_LOCAL_ENTRIES);
    }

    public SecurityStateStore(StringRedisTemplate redisTemplate) {
        this(redisTemplate, Clock.systemUTC(), DEFAULT_MAX_LOCAL_ENTRIES);
    }

    SecurityStateStore(StringRedisTemplate redisTemplate, Clock clock, int maxLocalEntries) {
        this.redisTemplate = redisTemplate;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.maxLocalEntries = Math.max(1, maxLocalEntries);
    }

    public void put(String key, String value, Duration ttl) {
        requireKey(key);
        Objects.requireNonNull(value, "value");
        Duration effectiveTtl = clampDuration(ttl);
        if (canTryRedis()) {
            try {
                redisTemplate.opsForValue().set(key, value, effectiveTtl);
                localEntries.remove(key);
                return;
            } catch (RuntimeException ex) {
                markRedisUnavailable(ex);
            }
        }
        long now = clock.millis();
        evictIfNeeded(now, key);
        localEntries.put(key, new Entry(value, now + effectiveTtl.toMillis()));
    }

    public Optional<String> get(String key) {
        requireKey(key);
        if (canTryRedis()) {
            try {
                String value = redisTemplate.opsForValue().get(key);
                if (value != null) {
                    return Optional.of(value);
                }
            } catch (RuntimeException ex) {
                markRedisUnavailable(ex);
            }
        }
        return getLocal(key);
    }

    public void delete(String key) {
        requireKey(key);
        localEntries.remove(key);
        if (canTryRedis()) {
            try {
                redisTemplate.delete(key);
            } catch (RuntimeException ex) {
                markRedisUnavailable(ex);
            }
        }
    }

    public Optional<String> consumeOnce(String key) {
        requireKey(key);
        if (canTryRedis()) {
            try {
                String value = redisTemplate.opsForValue().getAndDelete(key);
                if (value != null) {
                    localEntries.remove(key);
                    return Optional.of(value);
                }
            } catch (RuntimeException ex) {
                markRedisUnavailable(ex);
            }
        }
        Entry removed = localEntries.remove(key);
        if (removed == null || removed.isExpired(clock.millis())) {
            return Optional.empty();
        }
        return Optional.ofNullable(removed.value());
    }

    /**
     * 原子比对并消费状态值（用于 OTP 等防并发重放场景）：
     * Redis 可用时执行单次 Lua {@link DefaultRedisScript}；内存兜底使用 {@link ConcurrentHashMap#compute} 原子核销。
     */
    public CompareConsumeResult compareAndConsume(
            DefaultRedisScript<Long> compareDeleteScript,
            String key,
            String expectedValue) {
        requireKey(key);
        Objects.requireNonNull(compareDeleteScript, "compareDeleteScript");
        Objects.requireNonNull(expectedValue, "expectedValue");
        if (canTryRedis()) {
            try {
                Long res = redisTemplate.execute(compareDeleteScript, List.of(key), expectedValue);
                if (res != null) {
                    if (res == 1L) {
                        localEntries.remove(key);
                        return CompareConsumeResult.CONSUMED;
                    }
                    if (res == 0L) {
                        return CompareConsumeResult.MISMATCH;
                    }
                    if (res < 0L && !localEntries.containsKey(key)) {
                        return CompareConsumeResult.MISSING;
                    }
                }
            } catch (RuntimeException ex) {
                markRedisUnavailable(ex);
            }
        }
        long now = clock.millis();
        CompareConsumeResult[] outcome = {CompareConsumeResult.MISSING};
        localEntries.compute(key, (ignored, current) -> {
            if (current == null || current.isExpired(now)) {
                outcome[0] = CompareConsumeResult.MISSING;
                return null;
            }
            String stored = current.value();
            boolean matched = stored != null && MessageDigest.isEqual(
                    stored.getBytes(StandardCharsets.UTF_8),
                    expectedValue.getBytes(StandardCharsets.UTF_8));
            if (matched) {
                outcome[0] = CompareConsumeResult.CONSUMED;
                return null;
            }
            outcome[0] = CompareConsumeResult.MISMATCH;
            return current;
        });
        return outcome[0];
    }

    public long incrementWithWindow(String key, Duration window) {
        requireKey(key);
        Duration effectiveWindow = clampDuration(window);
        if (canTryRedis()) {
            try {
                Long count = redisTemplate.opsForValue().increment(key);
                if (count != null && count == 1L) {
                    redisTemplate.expire(key, effectiveWindow);
                }
                return count == null ? 1L : count;
            } catch (RuntimeException ex) {
                markRedisUnavailable(ex);
            }
        }
        long now = clock.millis();
        evictIfNeeded(now, key);
        long[] updated = {1L};
        localEntries.compute(key, (ignored, current) -> {
            if (current == null || current.isExpired(now)) {
                updated[0] = 1L;
                return new Entry("1", now + effectiveWindow.toMillis());
            }
            long next = parseLongOrZero(current.value()) + 1L;
            updated[0] = next;
            return new Entry(Long.toString(next), current.expiresAtMillis());
        });
        return updated[0];
    }

    public long getCount(String key) {
        return get(key).map(SecurityStateStore::parseLongOrZero).orElse(0L);
    }

    int localSize() {
        return localEntries.size();
    }

    private Optional<String> getLocal(String key) {
        Entry entry = localEntries.get(key);
        if (entry == null) {
            return Optional.empty();
        }
        if (entry.isExpired(clock.millis())) {
            localEntries.remove(key, entry);
            return Optional.empty();
        }
        return Optional.ofNullable(entry.value());
    }

    private void evictIfNeeded(long nowMillis, String incomingKey) {
        if (localEntries.size() < maxLocalEntries || localEntries.containsKey(incomingKey)) {
            return;
        }
        localEntries.entrySet().removeIf(e -> e.getValue().isExpired(nowMillis));
        if (localEntries.size() < maxLocalEntries) {
            return;
        }
        int toRemove = Math.max(1, localEntries.size() - maxLocalEntries + 1);
        localEntries.entrySet().stream()
                .sorted(Comparator.comparingLong(e -> e.getValue().expiresAtMillis()))
                .limit(toRemove)
                .map(Map.Entry::getKey)
                .toList()
                .forEach(localEntries::remove);
    }

    private boolean canTryRedis() {
        if (redisTemplate == null) {
            return false;
        }
        if (!redisTemporarilyUnavailable) {
            return true;
        }
        if (clock.millis() - lastRedisFailureAtMillis >= REDIS_RETRY_COOLDOWN_MS) {
            redisTemporarilyUnavailable = false;
            return true;
        }
        return false;
    }

    private void markRedisUnavailable(RuntimeException ex) {
        redisTemporarilyUnavailable = true;
        lastRedisFailureAtMillis = clock.millis();
        log.debug("security_state_store_redis_fallback errorType={}", ex.getClass().getSimpleName());
    }

    private static Duration clampDuration(Duration duration) {
        if (duration == null || duration.toMillis() < 1_000L) {
            return Duration.ofSeconds(1);
        }
        return duration;
    }

    private static void requireKey(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("key must not be blank");
        }
    }

    private static long parseLongOrZero(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0L;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }
}
