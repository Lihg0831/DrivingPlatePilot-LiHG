package com.jiakao.ydt.agent.graph.async;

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
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * 基于 Redis ZSet + Lua 的分布式 Agent 全局并发槽位协调器（仅在
 * {@code app.scaling.redis-enabled=true} 时激活；通过 {@link ObjectProvider} 延迟解析
 * {@link StringRedisTemplate}，避免早于 {@code RedisAutoConfiguration} 评估）。
 *
 * <p>Redis 缺失或不可用时自动进入 30s 冷却并降级 {@link LocalAgentAsyncQueueCoordinator}。</p>
 */
@Slf4j
@Primary
@Component
@ConditionalOnProperty(prefix = "app.scaling", name = "redis-enabled", havingValue = "true")
public class RedisAgentAsyncQueueCoordinator implements AgentAsyncQueueCoordinator {

    public static final String SLOTS_KEY = "ydt:agent:slots";
    private static final long REDIS_RETRY_COOLDOWN_MS = 30_000L;

    private static final DefaultRedisScript<Long> ACQUIRE_SLOT_SCRIPT = buildAcquireScript();
    private static final DefaultRedisScript<Long> RENEW_SLOT_SCRIPT = buildRenewScript();

    private final StringRedisTemplate redisTemplate;
    private final LocalAgentAsyncQueueCoordinator localCoordinator;

    private volatile boolean redisTemporarilyUnavailable = false;
    private volatile long lastRedisFailureAt = 0L;

    @Autowired
    public RedisAgentAsyncQueueCoordinator(
            ObjectProvider<StateRedisTemplateProvider> stateRedisProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            LocalAgentAsyncQueueCoordinator localCoordinator) {
        this.redisTemplate = StateRedisTemplateProvider.resolve(stateRedisProvider, redisTemplateProvider);
        this.localCoordinator = Objects.requireNonNull(localCoordinator, "localCoordinator");
    }

    public RedisAgentAsyncQueueCoordinator(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            LocalAgentAsyncQueueCoordinator localCoordinator) {
        this.redisTemplate = redisTemplateProvider == null ? null : redisTemplateProvider.getIfAvailable();
        this.localCoordinator = Objects.requireNonNull(localCoordinator, "localCoordinator");
    }

    public RedisAgentAsyncQueueCoordinator(
            StringRedisTemplate redisTemplate,
            LocalAgentAsyncQueueCoordinator localCoordinator) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate");
        this.localCoordinator = Objects.requireNonNull(localCoordinator, "localCoordinator");
    }

    @Override
    public boolean tryAcquireGlobalSlot(String tokenId, int maxGlobalCapacity, Duration leaseTtl) {
        if (tokenId == null || tokenId.isBlank() || maxGlobalCapacity <= 0) {
            return true;
        }
        long nowMs = System.currentTimeMillis();
        long expiresAtMs = nowMs + effectiveTtlMillis(leaseTtl);
        if (redisTemplate != null && canTryRedis()) {
            try {
                Long acquired = redisTemplate.execute(
                        ACQUIRE_SLOT_SCRIPT,
                        List.of(SLOTS_KEY),
                        String.valueOf(nowMs),
                        String.valueOf(expiresAtMs),
                        String.valueOf(maxGlobalCapacity),
                        tokenId);
                if (acquired != null) {
                    return acquired == 1L;
                }
                markRedisUnavailable(new IllegalStateException("Redis acquire slot script returned null"));
            } catch (RuntimeException ex) {
                markRedisUnavailable(ex);
            }
        }
        return localCoordinator.tryAcquireGlobalSlot(tokenId, maxGlobalCapacity, leaseTtl);
    }

    @Override
    public void renewGlobalSlot(String tokenId, Duration leaseTtl) {
        if (tokenId == null || tokenId.isBlank() || redisTemplate == null || !canTryRedis()) {
            return;
        }
        long expiresAtMs = System.currentTimeMillis() + effectiveTtlMillis(leaseTtl);
        try {
            redisTemplate.execute(
                    RENEW_SLOT_SCRIPT,
                    List.of(SLOTS_KEY),
                    String.valueOf(expiresAtMs),
                    tokenId);
        } catch (RuntimeException ex) {
            markRedisUnavailable(ex);
        }
    }

    @Override
    public void releaseGlobalSlot(String tokenId) {
        if (tokenId == null || tokenId.isBlank() || redisTemplate == null || !canTryRedis()) {
            return;
        }
        try {
            redisTemplate.opsForZSet().remove(SLOTS_KEY, tokenId);
        } catch (RuntimeException ex) {
            markRedisUnavailable(ex);
        }
    }

    @Override
    public void claimLease(long runId, String nodeId, Duration leaseTtl) {
        localCoordinator.claimLease(runId, nodeId, leaseTtl);
    }

    @Override
    public void renewLease(long runId, String nodeId, Duration leaseTtl) {
        localCoordinator.renewLease(runId, nodeId, leaseTtl);
    }

    @Override
    public int recoverExpiredLeases(LocalDateTime now) {
        return localCoordinator.recoverExpiredLeases(now);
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
        log.warn("agent_async_redis_coordinator_fallback errorType={}", ex.getClass().getSimpleName());
    }

    private static long effectiveTtlMillis(Duration leaseTtl) {
        return (leaseTtl == null || leaseTtl.toMillis() < 1_000L) ? 45_000L : leaseTtl.toMillis();
    }

    private static DefaultRedisScript<Long> buildAcquireScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText("""
                redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', ARGV[1])
                local cnt = redis.call('ZCARD', KEYS[1])
                if cnt < tonumber(ARGV[3]) then
                    redis.call('ZADD', KEYS[1], ARGV[2], ARGV[4])
                    return 1
                end
                return 0
                """);
        script.setResultType(Long.class);
        return script;
    }

    private static DefaultRedisScript<Long> buildRenewScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText("""
                if redis.call('ZSCORE', KEYS[1], ARGV[2]) ~= false then
                    redis.call('ZADD', KEYS[1], ARGV[1], ARGV[2])
                    return 1
                end
                return 0
                """);
        script.setResultType(Long.class);
        return script;
    }
}
