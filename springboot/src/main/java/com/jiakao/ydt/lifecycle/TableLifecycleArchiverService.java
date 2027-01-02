package com.jiakao.ydt.lifecycle;

import com.jiakao.ydt.alert.mapper.BizAlertNotificationMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.config.StateRedisTemplateProvider;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.mapper.BizMockExamSessionMapper;
import com.jiakao.ydt.mapper.SysRefreshTokenMapper;
import com.jiakao.ydt.realtime.ScalingProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/**
 * 高频表周期冷归档与 TTL 分批限速清理服务（包 6 R3 / AC-S6-11）。
 *
 * <p>严格分批按主键升序切片（{@code LIMIT batchSize}）并支持批次间让出 I/O，防止大表长事务锁表；
 * 多实例启用 Redis 时通过 {@code SET NX EX 600} 抢占唯一执行权；无 Redis 时单机 {@link AtomicBoolean} 防重入。</p>
 *
 * <p>注意：本方法不标注 {@code @AuditLog}，由 {@link LifecycleAdminController}（手动触发）与
 * {@link TableLifecycleScheduler}（定时调度）各自精准记账 1 条审计日志，避免重复记账。</p>
 */
@Slf4j
@Service
public class TableLifecycleArchiverService {

    public static final String REDIS_LOCK_KEY = "ydt:lifecycle:lock";
    private static final Duration REDIS_LOCK_TTL = Duration.ofSeconds(600);
    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = buildUnlockScript();

    private final TableLifecycleProperties properties;
    private final ScalingProperties scalingProperties;
    private final BizAiAgentRunMapper agentRunMapper;
    private final BizMockExamSessionMapper mockExamSessionMapper;
    private final BizAlertNotificationMapper alertNotificationMapper;
    private final SysRefreshTokenMapper refreshTokenMapper;
    private final BizChatMessageMapper chatMessageMapper;
    private final StringRedisTemplate redisTemplate;
    private final TransactionTemplate batchTxTemplate;

    private final AtomicBoolean localRunning = new AtomicBoolean(false);

    @Autowired
    public TableLifecycleArchiverService(
            TableLifecycleProperties properties,
            ObjectProvider<ScalingProperties> scalingPropertiesProvider,
            BizAiAgentRunMapper agentRunMapper,
            BizMockExamSessionMapper mockExamSessionMapper,
            BizAlertNotificationMapper alertNotificationMapper,
            SysRefreshTokenMapper refreshTokenMapper,
            BizChatMessageMapper chatMessageMapper,
            ObjectProvider<StateRedisTemplateProvider> stateRedisProvider,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectProvider<PlatformTransactionManager> txManagerProvider) {
        this(
                properties,
                scalingPropertiesProvider == null ? null : scalingPropertiesProvider.getIfAvailable(),
                agentRunMapper,
                mockExamSessionMapper,
                alertNotificationMapper,
                refreshTokenMapper,
                chatMessageMapper,
                StateRedisTemplateProvider.resolve(stateRedisProvider, redisTemplateProvider),
                txManagerProvider == null ? null : txManagerProvider.getIfAvailable());
    }

    public TableLifecycleArchiverService(
            TableLifecycleProperties properties,
            ObjectProvider<ScalingProperties> scalingPropertiesProvider,
            BizAiAgentRunMapper agentRunMapper,
            BizMockExamSessionMapper mockExamSessionMapper,
            BizAlertNotificationMapper alertNotificationMapper,
            SysRefreshTokenMapper refreshTokenMapper,
            BizChatMessageMapper chatMessageMapper,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectProvider<PlatformTransactionManager> txManagerProvider) {
        this(
                properties,
                scalingPropertiesProvider == null ? null : scalingPropertiesProvider.getIfAvailable(),
                agentRunMapper,
                mockExamSessionMapper,
                alertNotificationMapper,
                refreshTokenMapper,
                chatMessageMapper,
                redisTemplateProvider == null ? null : redisTemplateProvider.getIfAvailable(),
                txManagerProvider == null ? null : txManagerProvider.getIfAvailable());
    }

    public TableLifecycleArchiverService(
            TableLifecycleProperties properties,
            ScalingProperties scalingProperties,
            BizAiAgentRunMapper agentRunMapper,
            BizMockExamSessionMapper mockExamSessionMapper,
            BizAlertNotificationMapper alertNotificationMapper,
            SysRefreshTokenMapper refreshTokenMapper,
            BizChatMessageMapper chatMessageMapper,
            StringRedisTemplate redisTemplate) {
        this(properties, scalingProperties, agentRunMapper, mockExamSessionMapper,
                alertNotificationMapper, refreshTokenMapper, chatMessageMapper, redisTemplate, null);
    }

    public TableLifecycleArchiverService(
            TableLifecycleProperties properties,
            ScalingProperties scalingProperties,
            BizAiAgentRunMapper agentRunMapper,
            BizMockExamSessionMapper mockExamSessionMapper,
            BizAlertNotificationMapper alertNotificationMapper,
            SysRefreshTokenMapper refreshTokenMapper,
            BizChatMessageMapper chatMessageMapper,
            StringRedisTemplate redisTemplate,
            PlatformTransactionManager txManager) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.scalingProperties = scalingProperties != null ? scalingProperties : new ScalingProperties();
        this.agentRunMapper = Objects.requireNonNull(agentRunMapper, "agentRunMapper");
        this.mockExamSessionMapper = Objects.requireNonNull(mockExamSessionMapper, "mockExamSessionMapper");
        this.alertNotificationMapper = Objects.requireNonNull(alertNotificationMapper, "alertNotificationMapper");
        this.refreshTokenMapper = Objects.requireNonNull(refreshTokenMapper, "refreshTokenMapper");
        this.chatMessageMapper = Objects.requireNonNull(chatMessageMapper, "chatMessageMapper");
        this.redisTemplate = redisTemplate;
        this.batchTxTemplate = txManager == null ? null : new TransactionTemplate(txManager);
    }

    public LifecycleRunReport runLifecycleCleanup() {
        long startNanos = System.nanoTime();
        if (!localRunning.compareAndSet(false, true)) {
            return LifecycleRunReport.skipped("LOCAL_LOCK_BUSY");
        }
        String redisToken = null;
        try {
            if (scalingProperties.isRedisEnabled() && redisTemplate != null) {
                redisToken = UUID.randomUUID().toString();
                try {
                    Boolean acquired = redisTemplate.opsForValue().setIfAbsent(
                            REDIS_LOCK_KEY, redisToken, REDIS_LOCK_TTL);
                    if (!Boolean.TRUE.equals(acquired)) {
                        redisToken = null;
                        return LifecycleRunReport.skipped("REDIS_LOCK_HELD_BY_PEER");
                    }
                } catch (RuntimeException ex) {
                    redisToken = null;
                    log.warn("table_lifecycle_redis_lock_fallback errorType={}", ex.getClass().getSimpleName());
                }
            }

            LocalDateTime now = LocalDateTime.now();
            int batchSize = properties.effectiveBatchSize();
            int maxBatches = properties.effectiveMaxBatchesPerTable();
            long pauseMs = properties.effectiveBatchPauseMillis();
            boolean archiveEnabled = properties.isArchiveEnabled();

            TableCount agentRuns = cleanupAgentRuns(now, batchSize, maxBatches, pauseMs, archiveEnabled);
            TableCount mockSessions = cleanupSimpleTable(
                    "biz_mock_exam_session",
                    limit -> mockExamSessionMapper.selectLifecycleCleanableIds(
                            now.minusDays(properties.effectiveMockExamSessionRetentionDays()), limit),
                    mockExamSessionMapper::deleteBatchByIds,
                    batchSize, maxBatches, pauseMs);
            TableCount alerts = cleanupSimpleTable(
                    "biz_alert_notification",
                    limit -> alertNotificationMapper.selectLifecycleCleanableIds(
                            now.minusDays(properties.effectiveAlertReadRetentionDays()), limit),
                    alertNotificationMapper::deleteBatchByIds,
                    batchSize, maxBatches, pauseMs);
            TableCount expiredTokens = cleanupSimpleTable(
                    "sys_refresh_token_expired",
                    limit -> refreshTokenMapper.selectExpiredIdsForCleanup(
                            now.minusDays(properties.effectiveRefreshTokenRetentionDays()), limit),
                    refreshTokenMapper::deleteBatchByIds,
                    batchSize, maxBatches, pauseMs);
            TableCount revokedTokens = cleanupSimpleTable(
                    "sys_refresh_token_revoked",
                    limit -> refreshTokenMapper.selectRevokedIdsForCleanup(
                            now.minusDays(properties.effectiveRefreshTokenRetentionDays()), limit),
                    refreshTokenMapper::deleteBatchByIds,
                    batchSize, maxBatches, pauseMs);
            TableCount chatMessages = cleanupChatMessages(now, batchSize, maxBatches, pauseMs, archiveEnabled);

            long durationMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            TableCount totalTokens = new TableCount(
                    0,
                    expiredTokens.deleted() + revokedTokens.deleted());
            LifecycleRunReport report = new LifecycleRunReport(
                    false,
                    null,
                    durationMs,
                    agentRuns,
                    mockSessions,
                    alerts,
                    totalTokens,
                    chatMessages);
            log.info("table_lifecycle_cleanup_finished durationMs={} summary={}", durationMs, report.toSummary());
            return report;
        } finally {
            if (redisToken != null && redisTemplate != null) {
                releaseRedisLockQuietly(redisToken);
            }
            localRunning.set(false);
        }
    }

    private TableCount cleanupAgentRuns(
            LocalDateTime now, int batchSize, int maxBatches, long pauseMs, boolean archiveEnabled) {
        LocalDateTime cutoff = now.minusDays(properties.effectiveAgentRunRetentionDays());
        return runBatchedArchiveAndDelete(
                "biz_ai_agent_run",
                limit -> agentRunMapper.selectLifecycleArchivableIds(cutoff, limit),
                ids -> {
                    int archived = archiveEnabled ? agentRunMapper.archiveBatchByIds(ids, now) : 0;
                    int deleted = agentRunMapper.deleteBatchByIds(ids);
                    return new int[]{archived, deleted};
                },
                batchSize, maxBatches, pauseMs);
    }

    private TableCount cleanupChatMessages(
            LocalDateTime now, int batchSize, int maxBatches, long pauseMs, boolean archiveEnabled) {
        LocalDateTime cutoff = now.minusDays(properties.effectiveChatMessageRetentionDays());
        return runBatchedArchiveAndDelete(
                "biz_chat_message",
                limit -> chatMessageMapper.selectLifecycleArchivableIds(cutoff, limit),
                ids -> {
                    int archived = archiveEnabled ? chatMessageMapper.archiveBatchByIds(ids, now) : 0;
                    int deleted = chatMessageMapper.deleteBatchByIds(ids);
                    return new int[]{archived, deleted};
                },
                batchSize, maxBatches, pauseMs);
    }

    private TableCount cleanupSimpleTable(
            String tableName,
            Function<Integer, List<Long>> idSelector,
            ToIntFunction<List<Long>> batchDeleter,
            int batchSize,
            int maxBatches,
            long pauseMs) {
        return runBatchedArchiveAndDelete(
                tableName,
                idSelector,
                ids -> new int[]{0, batchDeleter.applyAsInt(ids)},
                batchSize, maxBatches, pauseMs);
    }

    private TableCount runBatchedArchiveAndDelete(
            String tableName,
            Function<Integer, List<Long>> idSelector,
            Function<List<Long>, int[]> batchProcessor,
            int batchSize,
            int maxBatches,
            long pauseMs) {
        long archivedTotal = 0L;
        long deletedTotal = 0L;
        for (int batch = 0; batch < maxBatches; batch++) {
            List<Long> ids = idSelector.apply(batchSize);
            if (ids == null || ids.isEmpty()) {
                break;
            }
            int[] counts = executeBatch(ids, batchProcessor);
            archivedTotal += Math.max(0, counts[0]);
            deletedTotal += Math.max(0, counts[1]);
            if (ids.size() < batchSize) {
                break;
            }
            if (pauseMs > 0L && batch + 1 < maxBatches) {
                sleepQuietly(tableName, pauseMs);
            }
        }
        return new TableCount(archivedTotal, deletedTotal);
    }

    private int[] executeBatch(List<Long> ids, Function<List<Long>, int[]> batchProcessor) {
        if (batchTxTemplate != null) {
            int[] result = batchTxTemplate.execute(status -> batchProcessor.apply(ids));
            return result != null ? result : new int[]{0, 0};
        }
        return batchProcessor.apply(ids);
    }

    private void releaseRedisLockQuietly(String token) {
        try {
            redisTemplate.execute(UNLOCK_SCRIPT, List.of(REDIS_LOCK_KEY), token);
        } catch (RuntimeException ex) {
            log.debug("table_lifecycle_redis_unlock_ignored errorType={}", ex.getClass().getSimpleName());
        }
    }

    private static void sleepQuietly(String tableName, long pauseMs) {
        try {
            Thread.sleep(pauseMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.debug("table_lifecycle_pause_interrupted table={}", tableName);
        }
    }

    private static DefaultRedisScript<Long> buildUnlockScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText("""
                if redis.call('GET', KEYS[1]) == ARGV[1] then
                    return redis.call('DEL', KEYS[1])
                end
                return 0
                """);
        script.setResultType(Long.class);
        return script;
    }

    public record TableCount(long archived, long deleted) {
    }

    public record LifecycleRunReport(
            boolean skipped,
            String skipReason,
            long durationMs,
            TableCount agentRuns,
            TableCount mockExamSessions,
            TableCount alertNotifications,
            TableCount refreshTokens,
            TableCount chatMessages) {

        static LifecycleRunReport skipped(String reason) {
            TableCount zero = new TableCount(0, 0);
            return new LifecycleRunReport(true, reason, 0L, zero, zero, zero, zero, zero);
        }

        public String toSummary() {
            if (skipped) {
                return "生命周期清理跳过: " + skipReason;
            }
            return String.format(
                    "agentRuns(归档%d/删%d), mockSessions(删%d), alerts(删%d), refreshTokens(删%d), chatMessages(归档%d/删%d), 耗时%dms",
                    agentRuns.archived(), agentRuns.deleted(),
                    mockExamSessions.deleted(),
                    alertNotifications.deleted(),
                    refreshTokens.deleted(),
                    chatMessages.archived(), chatMessages.deleted(),
                    durationMs);
        }
    }
}
