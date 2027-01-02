package com.jiakao.ydt.agent.modelconfig;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bounded LRU cache for protocol-specific raw {@link ChatModel} clients (SPEC-01 §11 / §17.1).
 *
 * <p>Keyed by {@code (provider, boundOrigin, baseUrl, modelName, apiKeyToken, keyVersion, timeoutMillis)}.
 * Supports key-version invalidation on master-key rotation and full eviction.</p>
 */
@Component
public class AgentModelClientCache {

    public static final Duration DEFAULT_TRANSPORT_TIMEOUT = Duration.ofSeconds(180);
    public static final int DEFAULT_MAX_CAPACITY = 64;

    private final AgentRawChatModelFactory factory;
    private final int maxCapacity;
    private final Map<CacheKey, ChatModel> entries;
    private final AtomicLong evictionCount = new AtomicLong();

    @Autowired
    public AgentModelClientCache(AgentRawChatModelFactory factory) {
        this(factory, DEFAULT_MAX_CAPACITY);
    }

    public AgentModelClientCache(AgentRawChatModelFactory factory, int maxCapacity) {
        this.factory = Objects.requireNonNull(factory, "factory must not be null");
        if (maxCapacity <= 0) {
            throw new IllegalArgumentException("maxCapacity must be positive");
        }
        this.maxCapacity = maxCapacity;
        this.entries = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<CacheKey, ChatModel> eldest) {
                return size() > AgentModelClientCache.this.maxCapacity;
            }
        };
    }

    public ChatModel getOrCreate(ResolvedAgentModelConfig config) {
        return getOrCreate(config, DEFAULT_TRANSPORT_TIMEOUT);
    }

    public ChatModel getOrCreate(ResolvedAgentModelConfig config, Duration timeout) {
        Objects.requireNonNull(config, "config must not be null");
        Duration effectiveTimeout = (timeout == null || timeout.isZero() || timeout.isNegative())
                ? DEFAULT_TRANSPORT_TIMEOUT
                : timeout;

        CacheKey key = cacheKeyOf(config, effectiveTimeout);
        synchronized (entries) {
            ChatModel existing = entries.get(key);
            if (existing != null) {
                return existing;
            }
        }

        ChatModel created = factory.create(config, effectiveTimeout);
        synchronized (entries) {
            ChatModel raced = entries.get(key);
            if (raced != null) {
                return raced;
            }
            entries.put(key, created);
            return created;
        }
    }

    public void evictAll() {
        synchronized (entries) {
            entries.clear();
        }
        evictionCount.incrementAndGet();
    }

    public void invalidateKeyVersion(int keyVersion) {
        synchronized (entries) {
            Iterator<Map.Entry<CacheKey, ChatModel>> iterator = entries.entrySet().iterator();
            while (iterator.hasNext()) {
                if (iterator.next().getKey().keyVersion() == keyVersion) {
                    iterator.remove();
                }
            }
        }
        evictionCount.incrementAndGet();
    }

    public long evictionCount() {
        return evictionCount.get();
    }

    public int size() {
        synchronized (entries) {
            return entries.size();
        }
    }

    private static CacheKey cacheKeyOf(ResolvedAgentModelConfig config, Duration timeout) {
        String fingerprint = config.apiKeyFingerprint();
        String apiKeyToken = (fingerprint != null && !fingerprint.isBlank())
                ? "fp:" + fingerprint
                : "sha256:" + sha256Hex(config.apiKey());
        return new CacheKey(
                config.provider(),
                config.apiKeyBoundOrigin(),
                config.baseUrl(),
                config.modelName(),
                apiKeyToken,
                config.keyVersion(),
                timeout.toMillis());
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    record CacheKey(
            AgentModelProvider provider,
            String boundOrigin,
            String baseUrl,
            String modelName,
            String apiKeyToken,
            int keyVersion,
            long timeoutMillis) {

        @Override
        public String toString() {
            return "CacheKey{"
                    + "provider=" + provider
                    + ", boundOrigin='" + boundOrigin + '\''
                    + ", baseUrl='" + baseUrl + '\''
                    + ", modelName='" + modelName + '\''
                    + ", apiKeyToken=[REDACTED]"
                    + ", keyVersion=" + keyVersion
                    + ", timeoutMillis=" + timeoutMillis
                    + '}';
        }
    }
}
