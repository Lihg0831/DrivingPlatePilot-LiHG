package com.jiakao.ydt.agent.graph.async;

import com.jiakao.ydt.agent.graph.model.AgentAsyncSubmission;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.config.StateRedisTemplateProvider;
import com.jiakao.ydt.security.SecurityUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongPredicate;

/**
 * SPEC-02A FR-2A-10 / §13 / AC-2A-09:
 * Short-window Redis deduplication for async Agent submissions.
 * Key format: agent:submit:{userId}:{roleCode}:{agentType}:{sha256(analysisType|periodDays|focus)}
 * Fails open on Redis unavailability without blocking submission.
 */
@Component
public class AgentAsyncSubmitDeduplicator {

    private static final Logger log = LoggerFactory.getLogger(AgentAsyncSubmitDeduplicator.class);
    static final Duration DEFAULT_TTL = Duration.ofSeconds(60);
    private static final long WARN_COOLDOWN_NANOS = Duration.ofSeconds(30).toNanos();

    private final StringRedisTemplate redisTemplate;
    private final Duration ttl;
    private final AtomicLong lastWarnNanos = new AtomicLong(0L);

    @Autowired
    public AgentAsyncSubmitDeduplicator(
            ObjectProvider<StateRedisTemplateProvider> stateRedisProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        this(StateRedisTemplateProvider.resolve(stateRedisProvider, redisTemplateProvider), DEFAULT_TTL);
    }

    public AgentAsyncSubmitDeduplicator(@Nullable StringRedisTemplate redisTemplate) {
        this(redisTemplate, DEFAULT_TTL);
    }

    AgentAsyncSubmitDeduplicator(@Nullable StringRedisTemplate redisTemplate, Duration ttl) {
        this.redisTemplate = redisTemplate;
        this.ttl = ttl == null || ttl.isNegative() || ttl.isZero() ? DEFAULT_TTL : ttl;
    }

    public String dedupKey(SecurityUser user, AgentGraphRequest request) {
        long userId = user == null || user.getId() == null ? 0L : user.getId();
        String roleCode = user == null || user.getRoleCode() == null ? "UNKNOWN" : user.getRoleCode().trim().toUpperCase();
        String agentType = request.agentType() != null && !request.agentType().isBlank()
                ? request.agentType().trim()
                : (request.graphId() != null && !request.graphId().isBlank() ? request.graphId().trim() : "AGENT");
        String analysis = request.analysisType() != null && !request.analysisType().isBlank()
                ? request.analysisType().trim()
                : (request.goal() == null ? "" : request.goal().trim());
        String period = request.periodDays() == null ? "" : String.valueOf(request.periodDays());
        String subject = request.subject() == null ? "" : String.valueOf(request.subject());
        String focus = request.input() == null ? "" : request.input().trim();
        String baseInput = analysis + "|" + period + "|" + subject + "|" + focus;
        if (request.studentPreferences() != null && !request.studentPreferences().isEmpty()) {
            baseInput = baseInput + "|" + request.studentPreferences().canonicalKey();
        }
        String fingerprint = sha256Hex(baseInput);
        return "agent:submit:" + userId + ":" + roleCode + ":" + agentType + ":" + fingerprint;
    }

    public Optional<AgentAsyncSubmission> findRunningDuplicate(
            SecurityUser user,
            AgentGraphRequest request,
            LongPredicate isRunStillRunning) {
        if (redisTemplate == null || user == null || user.getId() == null || request == null) {
            return Optional.empty();
        }
        String key = dedupKey(user, request);
        try {
            String raw = redisTemplate.opsForValue().get(key);
            if (raw == null || raw.isBlank()) {
                return Optional.empty();
            }
            ParsedEntry entry = parseEntry(raw);
            if (entry == null) {
                redisTemplate.delete(key);
                return Optional.empty();
            }
            if (isRunStillRunning != null && isRunStillRunning.test(entry.runId())) {
                return Optional.of(new AgentAsyncSubmission(
                        entry.runId(), AgentAsyncSubmission.STATUS_RUNNING, entry.graphId(), true));
            }
            redisTemplate.delete(key);
            return Optional.empty();
        } catch (RuntimeException ex) {
            warnControlled("find_duplicate", ex);
            return Optional.empty();
        }
    }

    public void recordRunning(SecurityUser user, AgentGraphRequest request, long runId, String graphId) {
        if (redisTemplate == null || user == null || user.getId() == null || request == null
                || runId <= 0 || graphId == null || graphId.isBlank()) {
            return;
        }
        String key = dedupKey(user, request);
        String value = runId + ":" + graphId;
        try {
            Boolean set = redisTemplate.opsForValue().setIfAbsent(key, value, ttl);
            if (Boolean.FALSE.equals(set)) {
                redisTemplate.opsForValue().set(key, value, ttl);
            }
        } catch (RuntimeException ex) {
            warnControlled("record_running", ex);
        }
    }

    public void clear(SecurityUser user, AgentGraphRequest request) {
        if (redisTemplate == null || user == null || user.getId() == null || request == null) {
            return;
        }
        try {
            redisTemplate.delete(dedupKey(user, request));
        } catch (RuntimeException ex) {
            warnControlled("clear", ex);
        }
    }

    private ParsedEntry parseEntry(String raw) {
        int colon = raw.indexOf(':');
        if (colon <= 0 || colon >= raw.length() - 1) {
            return null;
        }
        try {
            long runId = Long.parseLong(raw.substring(0, colon));
            String graphId = raw.substring(colon + 1);
            if (runId <= 0 || graphId.isBlank()) {
                return null;
            }
            return new ParsedEntry(runId, graphId);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private void warnControlled(String op, RuntimeException ex) {
        long now = System.nanoTime();
        long prev = lastWarnNanos.get();
        if (now - prev >= WARN_COOLDOWN_NANOS && lastWarnNanos.compareAndSet(prev, now)) {
            log.warn("ai_agent_async_dedup_degraded op={} errorType={}", op, ex.getClass().getSimpleName());
        }
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private record ParsedEntry(long runId, String graphId) {
    }
}
