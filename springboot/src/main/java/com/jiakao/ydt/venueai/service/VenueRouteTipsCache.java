package com.jiakao.ydt.venueai.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.venueai.config.VenueTipsProperties;
import com.jiakao.ydt.venueai.dto.VenueRouteTipsVO;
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
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 考场线路 AI 避坑清单热缓存（#6A）。
 *
 * <p>复用 {@code ChatStateStore} 同款 30 秒 Redis 不可用熔断器；Redis 可用时采用独立键
 * {@code ydt:ai:venue-tips:v1:{routeId}} + {@code opsForValue().set(key, json, ttl)} 与单键 {@code DEL}，
 * 不可用时自动降级至有界进程内 LRU（默认上限 500、TTL 6 小时）。</p>
 */
@Component
public class VenueRouteTipsCache {

    private static final Logger log = LoggerFactory.getLogger(VenueRouteTipsCache.class);
    public static final String REDIS_KEY_PREFIX = "ydt:ai:venue-tips:v1:";
    public static final long REDIS_RETRY_COOLDOWN_MS = 30_000L;

    private final VenueTipsProperties properties;
    @Nullable
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Map<Long, LocalCacheEntry> localCache;

    private volatile boolean redisTemporarilyUnavailable = false;
    private volatile long lastRedisFailureAtMs = 0L;

    @Autowired
    public VenueRouteTipsCache(
            VenueTipsProperties properties,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectMapper objectMapper) {
        this(
                properties,
                redisTemplateProvider == null ? null : redisTemplateProvider.getIfAvailable(),
                objectMapper,
                Clock.systemUTC());
    }

    public VenueRouteTipsCache(
            VenueTipsProperties properties,
            @Nullable StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            @Nullable Clock clock) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.redisTemplate = redisTemplate;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.localCache = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, LocalCacheEntry> eldest) {
                return size() > VenueRouteTipsCache.this.properties.boundedMaxCacheEntries();
            }
        };
    }

    public Optional<VenueRouteTipsVO> get(Long routeId, String expectedContentHash) {
        if (routeId == null || expectedContentHash == null || expectedContentHash.isBlank()) {
            return Optional.empty();
        }
        if (canTryRedis()) {
            try {
                String json = redisTemplate.opsForValue().get(redisKey(routeId));
                if (json != null && !json.isBlank()) {
                    CachedPayload payload = objectMapper.readValue(json, CachedPayload.class);
                    if (payload != null
                            && payload.tips() != null
                            && Objects.equals(expectedContentHash, payload.contentHash())) {
                        return Optional.of(payload.tips());
                    }
                    return Optional.empty();
                }
            } catch (RuntimeException ex) {
                markRedisUnavailable(ex);
            } catch (Exception ex) {
                log.debug("venue_tips_cache_deserialize_failed routeId={} errorType={}",
                        routeId, ex.getClass().getSimpleName());
                return Optional.empty();
            }
        }
        Instant now = clock.instant();
        synchronized (localCache) {
            LocalCacheEntry entry = localCache.get(routeId);
            if (entry == null) {
                return Optional.empty();
            }
            if (!entry.expiresAt().isAfter(now)) {
                localCache.remove(routeId);
                return Optional.empty();
            }
            if (!Objects.equals(expectedContentHash, entry.contentHash())) {
                return Optional.empty();
            }
            return Optional.of(entry.tips());
        }
    }

    public void put(Long routeId, String contentHash, VenueRouteTipsVO tips) {
        if (routeId == null || contentHash == null || contentHash.isBlank() || tips == null) {
            return;
        }
        Duration ttl = Duration.ofSeconds(properties.boundedCacheTtlSeconds());
        boolean storedInRedis = false;
        if (canTryRedis()) {
            try {
                String json = objectMapper.writeValueAsString(new CachedPayload(contentHash, tips));
                redisTemplate.opsForValue().set(redisKey(routeId), json, ttl);
                storedInRedis = true;
            } catch (RuntimeException ex) {
                markRedisUnavailable(ex);
            } catch (Exception ex) {
                log.debug("venue_tips_cache_serialize_failed routeId={} errorType={}",
                        routeId, ex.getClass().getSimpleName());
            }
        }
        if (storedInRedis) {
            synchronized (localCache) {
                localCache.remove(routeId);
            }
        } else {
            Instant expiresAt = clock.instant().plus(ttl);
            synchronized (localCache) {
                localCache.put(routeId, new LocalCacheEntry(contentHash, tips.venueId(), tips, expiresAt));
            }
        }
    }

    public void evictByRouteId(Long routeId) {
        if (routeId == null) {
            return;
        }
        if (canTryRedis()) {
            try {
                redisTemplate.delete(redisKey(routeId));
            } catch (RuntimeException ex) {
                markRedisUnavailable(ex);
            }
        }
        synchronized (localCache) {
            localCache.remove(routeId);
        }
    }

    public void evictByVenueId(Long venueId, @Nullable Collection<Long> routeIds) {
        if (routeIds != null) {
            for (Long routeId : routeIds) {
                if (routeId != null) {
                    evictByRouteId(routeId);
                }
            }
        }
        if (venueId != null) {
            synchronized (localCache) {
                localCache.entrySet().removeIf(e -> Objects.equals(venueId, e.getValue().venueId()));
            }
        }
    }

    public boolean isRedisTemporarilyUnavailable() {
        return redisTemporarilyUnavailable
                && (clock.millis() - lastRedisFailureAtMs) < REDIS_RETRY_COOLDOWN_MS;
    }

    public static String redisKey(Long routeId) {
        return REDIS_KEY_PREFIX + routeId;
    }

    private boolean canTryRedis() {
        if (redisTemplate == null) {
            return false;
        }
        if (!redisTemporarilyUnavailable) {
            return true;
        }
        if (clock.millis() - lastRedisFailureAtMs >= REDIS_RETRY_COOLDOWN_MS) {
            redisTemporarilyUnavailable = false;
            return true;
        }
        return false;
    }

    private void markRedisUnavailable(RuntimeException ex) {
        redisTemporarilyUnavailable = true;
        lastRedisFailureAtMs = clock.millis();
        log.debug("venue_tips_cache_redis_fallback errorType={}", ex.getClass().getSimpleName());
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record CachedPayload(String contentHash, VenueRouteTipsVO tips) {
    }

    private record LocalCacheEntry(
            String contentHash,
            @Nullable Long venueId,
            VenueRouteTipsVO tips,
            Instant expiresAt) {
    }
}
