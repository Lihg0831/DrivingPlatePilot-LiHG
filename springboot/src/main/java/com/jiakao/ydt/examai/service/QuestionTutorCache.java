package com.jiakao.ydt.examai.service;

import com.jiakao.ydt.examai.config.ExamAiProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hot-question first-round AI tutor explanation cache keyed by {@code (questionId, normalizedAnswer)}.
 *
 * <p>Uses a Redis Hash per question ({@code tutor:v1:q:{questionId}}) with key-level 24h TTL so
 * {@link #evictByQuestionId(Long)} performs a single atomic {@code DEL} without key scanning.
 * Automatically falls back to a bounded local LRU TTL cache when Redis is absent or unreachable.</p>
 */
@Component
public class QuestionTutorCache {

    private static final Logger log = LoggerFactory.getLogger(QuestionTutorCache.class);
    private static final String REDIS_KEY_PREFIX = "tutor:v1:q:";
    private static final long WARN_COOLDOWN_NANOS = Duration.ofSeconds(30).toNanos();

    private final ExamAiProperties properties;
    @Nullable
    private final StringRedisTemplate redisTemplate;
    private final Clock clock;
    private final AtomicLong lastWarnNanos = new AtomicLong(0L);
    private final Map<CacheKey, CacheEntry> localCache;

    @Autowired
    public QuestionTutorCache(
            ExamAiProperties properties,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        this(properties,
                redisTemplateProvider == null ? null : redisTemplateProvider.getIfAvailable(),
                Clock.systemUTC());
    }

    public QuestionTutorCache(
            ExamAiProperties properties,
            @Nullable StringRedisTemplate redisTemplate,
            Clock clock) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.redisTemplate = redisTemplate;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.localCache = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<CacheKey, CacheEntry> eldest) {
                return size() > QuestionTutorCache.this.properties.boundedCacheMaxEntries();
            }
        };
    }

    public Optional<String> get(Long questionId, String normalizedAnswer) {
        if (!properties.isCacheEnabled() || questionId == null) {
            return Optional.empty();
        }
        String field = normalizeAnswerField(normalizedAnswer);
        if (redisTemplate != null) {
            try {
                Object value = redisTemplate.opsForHash().get(redisKey(questionId), field);
                if (value instanceof String text && !text.isBlank()) {
                    return Optional.of(text);
                }
            } catch (RuntimeException ex) {
                warnControlled("get", ex);
            }
        }
        CacheKey key = new CacheKey(questionId, field);
        Instant now = clock.instant();
        synchronized (localCache) {
            CacheEntry entry = localCache.get(key);
            if (entry == null) {
                return Optional.empty();
            }
            if (!entry.expiresAt().isAfter(now)) {
                localCache.remove(key);
                return Optional.empty();
            }
            return Optional.of(entry.markdown());
        }
    }

    public void put(Long questionId, String normalizedAnswer, String markdown) {
        if (!properties.isCacheEnabled() || questionId == null || markdown == null || markdown.isBlank()) {
            return;
        }
        String field = normalizeAnswerField(normalizedAnswer);
        Duration ttl = Duration.ofHours(properties.boundedCacheTtlHours());
        boolean storedInRedis = false;
        if (redisTemplate != null) {
            try {
                String key = redisKey(questionId);
                redisTemplate.opsForHash().put(key, field, markdown);
                redisTemplate.expire(key, ttl);
                storedInRedis = true;
            } catch (RuntimeException ex) {
                warnControlled("put", ex);
            }
        }
        if (!storedInRedis) {
            CacheKey key = new CacheKey(questionId, field);
            Instant expiresAt = clock.instant().plus(ttl);
            synchronized (localCache) {
                localCache.put(key, new CacheEntry(markdown, expiresAt));
            }
        }
    }

    public void evictByQuestionId(Long questionId) {
        if (questionId == null) {
            return;
        }
        if (redisTemplate != null) {
            try {
                redisTemplate.delete(redisKey(questionId));
            } catch (RuntimeException ex) {
                warnControlled("evict", ex);
            }
        }
        synchronized (localCache) {
            localCache.entrySet().removeIf(entry -> questionId.equals(entry.getKey().questionId()));
        }
    }

    public static String normalizeAnswerField(String raw) {
        if (raw == null || raw.isBlank()) {
            return "NONE";
        }
        String compact = raw.replaceAll("[\\s,，、]+", "").toUpperCase(Locale.ROOT);
        if (compact.isEmpty()) {
            return "NONE";
        }
        if (compact.matches("[A-D]+")) {
            char[] chars = compact.toCharArray();
            Arrays.sort(chars);
            StringBuilder dedup = new StringBuilder(chars.length);
            for (char ch : chars) {
                if (dedup.isEmpty() || dedup.charAt(dedup.length() - 1) != ch) {
                    dedup.append(ch);
                }
            }
            return dedup.toString();
        }
        return compact.length() <= 32 ? compact : compact.substring(0, 32);
    }

    private static String redisKey(Long questionId) {
        return REDIS_KEY_PREFIX + questionId;
    }

    private void warnControlled(String op, RuntimeException ex) {
        long now = System.nanoTime();
        long prev = lastWarnNanos.get();
        if (now - prev >= WARN_COOLDOWN_NANOS && lastWarnNanos.compareAndSet(prev, now)) {
            log.warn("exam_tutor_cache_redis_degraded op={} errorType={}", op, ex.getClass().getSimpleName());
        }
    }

    private record CacheKey(Long questionId, String answerField) {
    }

    private record CacheEntry(String markdown, Instant expiresAt) {
    }
}
