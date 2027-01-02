package com.jiakao.ydt.security.ratelimit;

import com.jiakao.ydt.config.StateRedisTemplateProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * 基于 Redis + Lua 脚本的分布式原子固定窗口限流实现（仅在 {@code app.scaling.redis-enabled=true} 时激活；
 * 通过 {@link ObjectProvider} 延迟解析 {@link StringRedisTemplate}，避免早于 {@code RedisAutoConfiguration} 评估）。
 *
 * <p>Redis 缺失、不可用或异常时自动进入 30s 冷却并无感回落 {@link InMemoryRateLimitCounterStore}。</p>
 */
@Slf4j
@Primary
@Component
@ConditionalOnProperty(prefix = "app.scaling", name = "redis-enabled", havingValue = "true")
public class RedisLuaRateLimitCounterStore implements RateLimitCounterStore {

    private static final long REDIS_RETRY_COOLDOWN_MS = 30_000L;

    private static final DefaultRedisScript<Long> FIXED_WINDOW_SCRIPT = buildScript();

    private final StringRedisTemplate redisTemplate;
    private final InMemoryRateLimitCounterStore fallbackStore;

    private volatile boolean redisTemporarilyUnavailable = false;
    private volatile long lastRedisFailureAt = 0L;

    @Autowired
    public RedisLuaRateLimitCounterStore(
            ObjectProvider<StateRedisTemplateProvider> stateRedisProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            InMemoryRateLimitCounterStore fallbackStore) {
        this.redisTemplate = StateRedisTemplateProvider.resolve(stateRedisProvider, redisTemplateProvider);
        this.fallbackStore = Objects.requireNonNull(fallbackStore, "fallbackStore");
    }

    public RedisLuaRateLimitCounterStore(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            InMemoryRateLimitCounterStore fallbackStore) {
        this.redisTemplate = redisTemplateProvider == null ? null : redisTemplateProvider.getIfAvailable();
        this.fallbackStore = Objects.requireNonNull(fallbackStore, "fallbackStore");
    }

    public RedisLuaRateLimitCounterStore(
            StringRedisTemplate redisTemplate,
            InMemoryRateLimitCounterStore fallbackStore) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate");
        this.fallbackStore = Objects.requireNonNull(fallbackStore, "fallbackStore");
    }

    public RedisLuaRateLimitCounterStore(StringRedisTemplate redisTemplate) {
        this(redisTemplate, new InMemoryRateLimitCounterStore());
    }

    @Override
    public boolean tryAcquire(String key, int maxRequests, Duration window) {
        if (key == null || key.isBlank() || maxRequests <= 0) {
            return true;
        }
        Duration effectiveWindow = (window == null || window.toMillis() < 1_000L)
                ? Duration.ofSeconds(1)
                : window;
        long windowMs = effectiveWindow.toMillis();

        if (redisTemplate != null && canTryRedis()) {
            try {
                Long count = redisTemplate.execute(
                        FIXED_WINDOW_SCRIPT,
                        List.of(key),
                        String.valueOf(windowMs));
                if (count != null) {
                    return count <= maxRequests;
                }
                markRedisUnavailable(new IllegalStateException("Redis Lua rate limit script returned null"));
            } catch (RuntimeException ex) {
                markRedisUnavailable(ex);
            }
        }
        return fallbackStore.tryAcquire(key, maxRequests, effectiveWindow);
    }

    boolean isRedisTemporarilyUnavailable() {
        return redisTemporarilyUnavailable;
    }

    private boolean canTryRedis() {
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
        log.warn("rate_limit_redis_fallback errorType={}", ex.getClass().getSimpleName());
    }

    private static DefaultRedisScript<Long> buildScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText("""
                local current = redis.call('INCR', KEYS[1])
                if tonumber(current) == 1 or redis.call('PTTL', KEYS[1]) < 0 then
                    redis.call('PEXPIRE', KEYS[1], ARGV[1])
                end
                return current
                """);
        script.setResultType(Long.class);
        return script;
    }
}
