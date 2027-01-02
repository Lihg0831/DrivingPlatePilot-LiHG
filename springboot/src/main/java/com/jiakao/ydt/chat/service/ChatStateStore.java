package com.jiakao.ydt.chat.service;

import com.jiakao.ydt.config.StateRedisTemplateProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 聊天瞬态状态存储（WS 一次性 Ticket / 游客频控滑动窗口）：
 * Redis 可用时优先走 Redis，本地无 Redis 环境自动无感回落线程安全内存存储。
 */
@Slf4j
@Component
public class ChatStateStore {

    private record Entry(String value, long expiresAtMillis) {
        boolean isExpired(long now) {
            return now >= expiresAtMillis;
        }
    }

    private final StringRedisTemplate redisTemplate;
    private final Map<String, Entry> localEntries = new ConcurrentHashMap<>();
    private final Map<String, Deque<Long>> localRateWindows = new ConcurrentHashMap<>();
    private volatile boolean redisTemporarilyUnavailable = false;
    private volatile long lastRedisFailureAt = 0L;
    private static final long REDIS_RETRY_COOLDOWN_MS = 30_000L;

    @Autowired
    public ChatStateStore(
            ObjectProvider<StateRedisTemplateProvider> stateRedisProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        this.redisTemplate = StateRedisTemplateProvider.resolve(stateRedisProvider, redisTemplateProvider);
    }

    public ChatStateStore(ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        this.redisTemplate = redisTemplateProvider == null ? null : redisTemplateProvider.getIfAvailable();
    }

    public ChatStateStore() {
        this.redisTemplate = null;
    }

    public ChatStateStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public void putWithTtl(String key, String value, Duration ttl) {
        long ttlMs = Math.max(1_000L, ttl.toMillis());
        if (canTryRedis()) {
            try {
                redisTemplate.opsForValue().set(key, value, ttl);
                return;
            } catch (RuntimeException ex) {
                markRedisUnavailable(ex);
            }
        }
        cleanupLocalIfNeeded();
        localEntries.put(key, new Entry(value, System.currentTimeMillis() + ttlMs));
    }

    public Optional<String> getAndDelete(String key) {
        if (canTryRedis()) {
            try {
                String val = redisTemplate.opsForValue().getAndDelete(key);
                if (val != null) {
                    return Optional.of(val);
                }
            } catch (RuntimeException ex) {
                markRedisUnavailable(ex);
            }
        }
        Entry removed = localEntries.remove(key);
        if (removed == null || removed.isExpired(System.currentTimeMillis())) {
            return Optional.empty();
        }
        return Optional.ofNullable(removed.value());
    }

    /**
     * 滑动/固定窗口限流：Redis 可用时优先走 Redis 原子计数，不可用时回退带过期淘汰的本地滑动窗口。
     */
    public boolean tryAcquireRateLimit(String key, int maxCount, Duration window) {
        long windowMs = Math.max(1_000L, window.toMillis());
        if (canTryRedis()) {
            try {
                long bucket = System.currentTimeMillis() / windowMs;
                String redisKey = key + ":" + bucket;
                Long count = redisTemplate.opsForValue().increment(redisKey);
                if (count != null && count == 1L) {
                    redisTemplate.expire(redisKey, Duration.ofMillis(windowMs + 1_000L));
                }
                return count == null || count <= maxCount;
            } catch (RuntimeException ex) {
                markRedisUnavailable(ex);
            }
        }
        cleanupRateWindowsIfNeeded(windowMs);
        long now = System.currentTimeMillis();
        Deque<Long> timestamps = localRateWindows.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && now - timestamps.peekFirst() >= windowMs) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxCount) {
                return false;
            }
            timestamps.addLast(now);
            return true;
        }
    }

    private void cleanupRateWindowsIfNeeded(long windowMs) {
        if (localRateWindows.size() < 256) {
            return;
        }
        long now = System.currentTimeMillis();
        localRateWindows.entrySet().removeIf(entry -> {
            Deque<Long> q = entry.getValue();
            synchronized (q) {
                while (!q.isEmpty() && now - q.peekFirst() >= windowMs) {
                    q.pollFirst();
                }
                return q.isEmpty();
            }
        });
    }

    private boolean canTryRedis() {
        if (redisTemplate == null) {
            return false;
        }
        if (!redisTemporarilyUnavailable) {
            return true;
        }
        if (System.currentTimeMillis() - lastRedisFailureAt >= REDIS_RETRY_COOLDOWN_MS) {
            redisTemporarilyUnavailable = false;
            return true;
        }
        return false;
    }

    private void markRedisUnavailable(RuntimeException ex) {
        redisTemporarilyUnavailable = true;
        lastRedisFailureAt = System.currentTimeMillis();
        log.debug("chat_state_store_redis_fallback errorType={}", ex.getClass().getSimpleName());
    }

    private void cleanupLocalIfNeeded() {
        if (localEntries.size() < 256) {
            return;
        }
        long now = System.currentTimeMillis();
        localEntries.entrySet().removeIf(e -> e.getValue().isExpired(now));
    }
}
