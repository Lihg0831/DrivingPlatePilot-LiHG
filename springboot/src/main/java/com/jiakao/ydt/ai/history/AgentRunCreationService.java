package com.jiakao.ydt.ai.history;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelRunPin;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.security.SecurityUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLSyntaxErrorException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Agent 运行记录创建服务（SPEC-06 FR-06-05 / T6-5）。
 *
 * <p>负责校验属主与角色边界、固化模型快照与入队时间、构造初始 {@code RUNNING} 行，
 * 并在旧库缺 {@code queued_at} 列时自动降级重试。</p>
 */
@Slf4j
@Service
public class AgentRunCreationService {

    static final String RUNNING = "RUNNING";
    static final Map<String, String> ROLE_AGENT = Map.of(
            "STUDENT", "STUDENT_DRIVING",
            "COACH", "COACH_TEACHING",
            "SCHOOL", "SCHOOL_OPERATION",
            "ADMIN", "ADMIN_GOVERNANCE");

    private static final ThreadLocal<LocalDateTime> PENDING_QUEUED_AT = new ThreadLocal<>();

    private final BizAiAgentRunMapper mapper;
    private final AiHistoryJsonCodec jsonCodec;

    public AgentRunCreationService(BizAiAgentRunMapper mapper, AiHistoryJsonCodec jsonCodec) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec");
    }

    public static <T> T withPendingQueuedAt(LocalDateTime queuedAt, Supplier<T> action) {
        Objects.requireNonNull(action, "action");
        LocalDateTime previous = PENDING_QUEUED_AT.get();
        if (queuedAt == null) {
            PENDING_QUEUED_AT.remove();
        } else {
            PENDING_QUEUED_AT.set(queuedAt);
        }
        try {
            return action.get();
        } finally {
            if (previous == null) {
                PENDING_QUEUED_AT.remove();
            } else {
                PENDING_QUEUED_AT.set(previous);
            }
        }
    }

    public static LocalDateTime consumePendingQueuedAt() {
        LocalDateTime queuedAt = PENDING_QUEUED_AT.get();
        PENDING_QUEUED_AT.remove();
        return queuedAt;
    }

    @Transactional
    public long start(
            SecurityUser user,
            String agentType,
            String title,
            Object request,
            long maxExecutionMillis) {
        return start(user, agentType, title, request, maxExecutionMillis,
                AiAgentRunService.DEFAULT_STALE_GRACE_MILLIS);
    }

    @Transactional
    public long start(
            SecurityUser user,
            String agentType,
            String title,
            Object request,
            long maxExecutionMillis,
            long staleGraceMillis) {
        return start(user, agentType, title, request, maxExecutionMillis, staleGraceMillis, null);
    }

    @Transactional
    public long start(
            SecurityUser user,
            String agentType,
            String title,
            Object request,
            long maxExecutionMillis,
            long staleGraceMillis,
            String graphId) {
        return start(user, agentType, title, request, maxExecutionMillis, staleGraceMillis, graphId, null);
    }

    @Transactional
    public long start(
            SecurityUser user,
            String agentType,
            String title,
            Object request,
            long maxExecutionMillis,
            long staleGraceMillis,
            String graphId,
            AgentModelRunPin modelPin) {
        LocalDateTime pendingQueuedAt = consumePendingQueuedAt();
        return start(user, agentType, title, request, maxExecutionMillis, staleGraceMillis,
                graphId, modelPin, pendingQueuedAt);
    }

    @Transactional
    public long start(
            SecurityUser user,
            String agentType,
            String title,
            Object request,
            long maxExecutionMillis,
            long staleGraceMillis,
            String graphId,
            AgentModelRunPin modelPin,
            LocalDateTime queuedAt) {
        Owner owner = owner(user);
        String normalizedAgentType = allowedAgentType(owner, agentType);
        if (staleGraceMillis < 0) {
            throw new BusinessException("Agent 执行时限无效");
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expiresAt;
        try {
            long executionMillis = Math.max(maxExecutionMillis, 1L);
            expiresAt = now.plus(Duration.ofMillis(executionMillis).plusMillis(staleGraceMillis));
        } catch (ArithmeticException | DateTimeException error) {
            throw new BusinessException("Agent 执行时限无效");
        }

        BizAiAgentRun row = new BizAiAgentRun();
        row.setUserId(owner.userId());
        row.setRoleCode(owner.roleCode());
        row.setAgentType(normalizedAgentType);
        row.setGraphId(AgentRunTrajectoryWriter.boundedGraphId(graphId));
        applyModelPin(row, modelPin);
        row.setQueuedAt(queuedAt);
        row.setTitle(boundedText(title, 128, "Agent 任务"));
        row.setRequestJson(jsonCodec.writeAgentRequest(request));
        row.setStatus(RUNNING);
        row.setDegraded(false);
        row.setStartedAt(now);
        row.setExpiresAt(expiresAt);
        row.setDurationMs(0L);
        row.setCreateTime(now);
        row.setUpdateTime(now);
        int inserted;
        try {
            inserted = mapper.insert(row);
        } catch (BadSqlGrammarException missingMetricColumn) {
            boolean hasOptional = queuedAt != null || hasLeaseFields(row);
            if (!hasOptional || !graphColumnsAbsent(missingMetricColumn)) {
                throw missingMetricColumn;
            }
            log.warn("ai_agent_run_start_metrics_fallback reason=metrics_or_lease_columns_missing detail={}",
                    missingMetricColumn.getMostSpecificCause().getMessage());
            row.setQueuedAt(null);
            clearLeaseFields(row);
            inserted = mapper.insert(row);
        }
        if (inserted != 1 || row.getId() == null) {
            throw new BusinessException("Agent 运行记录创建失败");
        }
        return row.getId();
    }

    static void applyModelPin(BizAiAgentRun row, AgentModelRunPin modelPin) {
        if (modelPin == null) {
            return;
        }
        row.setModelScopeCode(modelPin.scope() != null ? boundedNullable(modelPin.scope().name(), 16) : null);
        row.setModelGlobalRevision(modelPin.globalRevision());
        row.setModelRoleRevision(modelPin.roleRevision());
        row.setModelName(boundedNullable(modelPin.modelName(), 128));
        row.setModelBaseUrl(boundedNullable(modelPin.baseUrl(), 512));
        row.setModelConfigSource(modelPin.source() != null ? boundedNullable(modelPin.source().name(), 16) : null);
    }

    static Owner owner(SecurityUser user) {
        if (user == null || user.getId() == null
                || user.getRoleCode() == null || user.getRoleCode().isBlank()) {
            throw new BusinessException("用户身份无效");
        }
        return new Owner(user.getId(), user.getRoleCode().trim().toUpperCase(Locale.ROOT));
    }

    static String allowedAgentType(Owner owner, String agentType) {
        String normalized = agentType == null ? "" : agentType.trim().toUpperCase(Locale.ROOT);
        if (!normalized.equals(ROLE_AGENT.get(owner.roleCode()))) {
            throw new BusinessException("当前角色无权访问该 Agent 类型");
        }
        return normalized;
    }

    static LambdaQueryWrapper<BizAiAgentRun> ownerRun(Owner owner, long runId) {
        return new LambdaQueryWrapper<BizAiAgentRun>()
                .eq(BizAiAgentRun::getId, runId)
                .eq(BizAiAgentRun::getUserId, owner.userId())
                .eq(BizAiAgentRun::getRoleCode, owner.roleCode());
    }

    static boolean graphColumnsAbsent(BadSqlGrammarException failure) {
        if (!(failure.getCause() instanceof SQLSyntaxErrorException cause)) {
            return false;
        }
        String message = cause.getMessage();
        return message != null && message.contains("Unknown column");
    }

    static String boundedText(String value, int maxCodePoints, String fallback) {
        String normalized = AgentRunTrajectoryWriter.normalizeWhitespace(value);
        if (normalized.isEmpty()) {
            normalized = fallback;
        }
        int count = Math.min(maxCodePoints, normalized.codePointCount(0, normalized.length()));
        return normalized.substring(0, normalized.offsetByCodePoints(0, count));
    }

    static String nullableBoundedText(String value, int maxCodePoints) {
        if (value == null) {
            return null;
        }
        String normalized = AgentRunTrajectoryWriter.normalizeWhitespace(value);
        int count = Math.min(maxCodePoints, normalized.codePointCount(0, normalized.length()));
        return normalized.substring(0, normalized.offsetByCodePoints(0, count));
    }

    static String boundedNullable(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    private static boolean hasLeaseFields(BizAiAgentRun row) {
        return row.getLeaseOwner() != null
                || row.getLeaseHeartbeatAt() != null
                || row.getLeaseExpiresAt() != null;
    }

    private static void clearLeaseFields(BizAiAgentRun row) {
        row.setLeaseOwner(null);
        row.setLeaseHeartbeatAt(null);
        row.setLeaseExpiresAt(null);
    }

    record Owner(Long userId, String roleCode) {
    }
}
