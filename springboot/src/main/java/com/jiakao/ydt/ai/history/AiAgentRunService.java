package com.jiakao.ydt.ai.history;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.trajectory.DatabaseTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryRecord;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryRecorder;
import com.jiakao.ydt.agent.modelconfig.AgentModelRunPin;
import com.jiakao.ydt.agent.observability.AgentRunMetrics;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.dto.aihistory.AiAgentRunDetail;
import com.jiakao.ydt.dto.aihistory.AiAgentRunListResponse;
import com.jiakao.ydt.dto.aihistory.AiAgentRunModelAudit;
import com.jiakao.ydt.dto.aihistory.AiAgentRunSummary;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.security.SecurityUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.SQLSyntaxErrorException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Slf4j
@Service
public class AiAgentRunService {

    private static final String RUNNING = "RUNNING";
    private static final String FAILED = "FAILED";

    /**
     * 运行状态的公开闭集（{@link #list} 的可选 {@code status} 过滤只接受这四个）。
     *
     * <p>页面恢复只读 {@value #RUNNING}，但状态过滤是通用只读能力，因此这里把设计 §8.5 的
     * 三档终态与运行态一起固定下来：客户端传入任何别的值都是边界错误，而不是被静默忽略
     * （静默忽略会让页面以为"没有 RUNNING"，从而重复提交）。</p>
     */
    public static final Set<String> STATUSES =
            Set.of(RUNNING, "SUCCEEDED", "DEGRADED", FAILED);

    /**
     * 列表页需要的列（<strong>显式投影</strong>）：{@code summary(...)} 的输入加上行 ID。
     *
     * <p>刻意<strong>不</strong>含 {@code trajectory_json}/{@code result_json}/
     * {@code tool_trace_json}/{@code request_json}：轨迹列约 20 KB/行，一页 50 行就是 1 MB
     * 与一次详情接口无关的读放大。详情 {@link #detail} 走自己的 {@code selectOne}，因此
     * 这个投影绝不会让详情读到空轨迹。</p>
     */
    private static final List<SFunction<BizAiAgentRun, ?>> SUMMARY_COLUMNS = List.of(
            BizAiAgentRun::getId,
            BizAiAgentRun::getAgentType,
            BizAiAgentRun::getTitle,
            BizAiAgentRun::getStatus,
            BizAiAgentRun::getDegraded,
            BizAiAgentRun::getSummary,
            BizAiAgentRun::getStartedAt,
            BizAiAgentRun::getCompletedAt,
            BizAiAgentRun::getDurationMs);

    /**
     * "服务中断导致没跑成"的稳定 {@code error_type}。
     *
     * <p>两个写入者共用它：stale 恢复（{@link #recoverStale}）与异步执行器在应用关闭时丢弃
     * "已建行但从未执行"的任务（{@code AgentGraphExecutionService#abandon}）。共用同一个值意味着
     * 历史读者只需要认识一种形状，而不会看到两种"孤儿 RUNNING 的收场"。</p>
     */
    public static final String FAILURE_INTERRUPTED = "Interrupted";

    /** 与 {@link #FAILURE_INTERRUPTED} 配套的固定文案（绝不回显内部异常文本）。 */
    public static final String MESSAGE_INTERRUPTED = "Agent 运行超时或服务中断";

    /**
     * 缺省的 stale 宽限：{@code expires_at = started_at + 运行预算 + 本值}。
     *
     * <p>它是"这条运行已经不可能再产出终态"的余量（收尾写库、时钟抖动、进程重启后的最后一段）。
     * <strong>排队等待也要算进去</strong>：异步任务可能在有界队列里排队，因此异步入口会传入一个
     * 更大的宽限（见 {@code AgentGraphExecutionService#prepareAsync}）；同步入口沿用本缺省，
     * 所以同步行的 {@code expires_at} 语义逐字不变。</p>
     */
    public static final long DEFAULT_STALE_GRACE_MILLIS = 60_000L;

    /** {@code graph_id} 列宽（{@code varchar(64)} ascii）。 */
    private static final int MAX_GRAPH_ID_CHARS = 64;

    private static final Map<String, String> ROLE_AGENT = Map.of(
            "STUDENT", "STUDENT_DRIVING",
            "COACH", "COACH_TEACHING",
            "SCHOOL", "SCHOOL_OPERATION",
            "ADMIN", "ADMIN_GOVERNANCE");

    private final BizAiAgentRunMapper mapper;
    private final AiHistoryJsonCodec jsonCodec;
    private final TrajectoryRecorder trajectoryRecorder;

    /**
     * 库里还有 {@code graph_id}（以及同迁移加的 {@code trajectory_json}）吗。
     *
     * <p>只有 {@link #backfillStaleGraphIds} 读它。初始为 {@code true}，让"库是最新的"这条
     * 正常路径一次探测都不发。只在<strong>真的撞上"列不存在"</strong>时翻成 {@code false}，
     * 并且<strong>永久</strong>缓存到进程结束：schema 落后是部署事实，不是瞬时抖动，重探只会
     * 把同一条注定失败的 SQL 和同一条 WARN 刷进每一次列表/详情读取。</p>
     *
     * <p>代价是有意接受的：DBA 在中途补上列之后，本进程要重启才会恢复补写。补写本身也只是
     * "把历史 RUNNING 行的图 ID 从请求摘要里读回来"的增强，晚一次重启不影响任何终态。</p>
     */
    private volatile boolean graphColumnsAvailable = true;

    /**
     * 生产装配：终态轨迹经持久化缝（Task 13 的 {@code TrajectoryRecorder}）落到
     * {@code trajectory_json}。seam 是<strong>策略</strong>（数据库开/JSONL 关、JSONL 路径与
     * 结构化日志），运行行仍然是唯一写入者——见 {@link #applyGraphFields}。
     */
    @Autowired
    public AiAgentRunService(BizAiAgentRunMapper mapper, AiHistoryJsonCodec jsonCodec,
                             TrajectoryRecorder trajectoryRecorder) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec");
        this.trajectoryRecorder = Objects.requireNonNull(trajectoryRecorder, "trajectoryRecorder");
    }

    /**
     * 兼容构造器（Task 12 的形状）：使用缺省轨迹策略——数据库 sink 开、JSONL sink 关、
     * 不输出结构化日志。它只服务于嵌入式装配与既有单测；生产上下文走三参构造器。
     */
    public AiAgentRunService(BizAiAgentRunMapper mapper, AiHistoryJsonCodec jsonCodec) {
        this(mapper, jsonCodec, new DatabaseTrajectoryRecorder(
                new AiAgentProperties.Graph().getTrajectory(), jsonCodec, null, null));
    }

    /**
     * 创建一条 {@code RUNNING} 运行记录，{@code expires_at} = 现在 + 预算 + 缺省宽限。
     *
     * <p>同步入口（以及既有的嵌入式调用）保持这个形状；异步入口需要把排队等待也算进
     * {@code expires_at}，因此走 {@link #start(SecurityUser, String, String, Object, long, long)}。</p>
     */
    @Transactional
    public long start(
            SecurityUser user,
            String agentType,
            String title,
            Object request,
            long maxExecutionMillis) {
        return start(user, agentType, title, request, maxExecutionMillis,
                DEFAULT_STALE_GRACE_MILLIS);
    }

    /**
     * 同上，并显式给出 stale 宽限。
     *
     * <p>异步入口用它在 {@code expires_at} 里预留"最坏排队等待"：一个排队中的任务只要还没开跑，
     * 它的行就<strong>不会</strong>被 {@link #recoverStale} 收走，页面因此不会把一条还能跑完的运行
     * 提前标成失败。</p>
     *
     * @param staleGraceMillis 预算之外还允许存活多久（必须 &gt;= 0）
     */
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

    /**
     * 同上，并在<strong>建行时</strong>就写上服务端选定的 {@code graph_id}（Task 16 carry-over 5）。
     *
     * <p><b>为什么值得在 {@code RUNNING} 行上就写</b>：{@code graph_id} 是服务端在建行之前就
     * 已经确定的身份（图 ID 由目录选定），终态写入只是<em>再写一次同样的值</em>。若只在终态写，
     * 一条仍在运行（或排队、或崩溃后被 stale 收走）的行读详情时会得到 {@code graphId=null}，
     * 而异步提交响应里明明已经有它——页面拿同一个 runId 会读到两种图身份。</p>
     *
     * <p>旧调用点（同步入口、既有嵌入式调用）继续走六参重载，{@code graph_id} 保持 {@code NULL}
     * 直到终态写入，行为与 Task 16 之前逐字一致。</p>
     *
     * @param graphId 服务端选定的图 ID；{@code null}/空串表示"建行时还不知道"（等于旧行为）
     */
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

    /**
     * 同上，并在建行时固化本次运行的非敏感模型审计元数据（SPEC-01 §9.2 / §13.2）。
     *
     * @param modelPin 不可变模型修订摘要；{@code null} 时保持 6 个新增列为 {@code NULL}（旧调用点兼容）
     */
    private static final ThreadLocal<LocalDateTime> PENDING_QUEUED_AT = new ThreadLocal<>();
    private static final ThreadLocal<AgentRunMetrics> PENDING_METRICS = new ThreadLocal<>();

    public static <T> T withPendingQueuedAt(LocalDateTime queuedAt, java.util.function.Supplier<T> action) {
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

    public static AgentRunMetrics currentPendingMetrics() {
        return PENDING_METRICS.get();
    }

    public static void withPendingMetrics(AgentRunMetrics metrics, Runnable action) {
        AgentRunMetrics previous = PENDING_METRICS.get();
        if (metrics == null) {
            PENDING_METRICS.remove();
        } else {
            PENDING_METRICS.set(metrics);
        }
        try {
            action.run();
        } finally {
            if (previous == null) {
                PENDING_METRICS.remove();
            } else {
                PENDING_METRICS.set(previous);
            }
        }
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
        LocalDateTime pendingQueuedAt = PENDING_QUEUED_AT.get();
        PENDING_QUEUED_AT.remove();
        return start(user, agentType, title, request, maxExecutionMillis, staleGraceMillis,
                graphId, modelPin, pendingQueuedAt);
    }

    /**
     * 同上，并在异步建行时持久化 {@code queued_at}（SPEC-03 T3-1, AC-03-02 schema-lag 容错）。
     */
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
        row.setGraphId(boundedGraphId(graphId));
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
            if (queuedAt == null || !graphColumnsAbsent(missingMetricColumn)) {
                throw missingMetricColumn;
            }
            log.warn("ai_agent_run_start_metrics_fallback reason=metrics_columns_missing detail={}",
                    missingMetricColumn.getMostSpecificCause().getMessage());
            row.setQueuedAt(null);
            inserted = mapper.insert(row);
        }
        if (inserted != 1 || row.getId() == null) {
            throw new BusinessException("Agent 运行记录创建失败");
        }
        return row.getId();
    }

    /**
     * 只读查询：这一行是否仍然是当前属主的 {@code RUNNING}。
     *
     * <p>异步 worker 在开跑前用它做一次预检：行已经被 {@link #recoverStale} 收成 {@code FAILED}
     * （例如排队时间超过了 {@code expires_at}）时，worker 直接跳过，而不是白烧一整份 120 秒预算、
     * 最后在终态写入时被"运行不存在或已结束"拒掉。本方法不做任何恢复或写入。</p>
     */
    public boolean isRunning(SecurityUser user, long runId) {
        Owner owner = owner(user);
        return mapper.selectOne(ownerRun(owner, runId)
                .eq(BizAiAgentRun::getStatus, RUNNING)) != null;
    }

    @Transactional
    public void complete(
            SecurityUser user,
            long runId,
            Object result,
            List<AiAgentToolTrace> trace,
            boolean degraded,
            String summary) {
        complete(user, runId, result, trace, degraded, summary, null, null, null);
    }

    /**
     * 终态写入：结果、工具摘要<strong>以及</strong>图身份与脱敏轨迹（Task 12）。
     *
     * <p><b>一次写入</b>：{@code graph_id} 与 {@code trajectory_json} 和状态、结果、耗时同处一条
     * {@code UPDATE}，因此不存在"运行已结束但轨迹还没落"的中间态。</p>
     *
     * <p><b>轨迹只来自 recorder</b>：{@code trajectory} 是调用方传入的
     * {@code AgentTrajectoryRecorder.events()}，本类不再做任何"从状态键/结果反推轨迹"的事。
     * 事件在产生点就已经脱敏（先脱敏再 hash），因此这里序列化的是脱敏结果。</p>
     *
     * @param graphId       服务端选定的图 ID；{@code null} 表示调用方不提供（旧调用点），
     *                      此时该列保持原值（MyBatis-Plus 的 {@code NOT_NULL} 策略不会写 null）
     * @param orchestration 图编排摘要；非空时与结果写在同一个 JSON 对象里（见
     *                      {@link AiHistoryJsonCodec#writeAgentResult(Object, Object)}）
     * @param trajectory    脱敏轨迹事件；{@code null} 表示调用方不提供，该列保持原值
     */
    @Transactional
    public void complete(
            SecurityUser user,
            long runId,
            Object result,
            List<AiAgentToolTrace> trace,
            boolean degraded,
            String summary,
            String graphId,
            AgentOrchestration orchestration,
            List<AgentTrajectoryEvent> trajectory) {
        AgentRunMetrics pendingMetrics = PENDING_METRICS.get();
        PENDING_METRICS.remove();
        complete(user, runId, result, trace, degraded, summary, graphId, orchestration, trajectory, pendingMetrics);
    }

    /**
     * 终态写入（含 SPEC-03 聚合观测指标，同一条 terminal UPDATE；若缺列则自动降级重试不阻断任务）。
     */
    @Transactional
    public void complete(
            SecurityUser user,
            long runId,
            Object result,
            List<AiAgentToolTrace> trace,
            boolean degraded,
            String summary,
            String graphId,
            AgentOrchestration orchestration,
            List<AgentTrajectoryEvent> trajectory,
            AgentRunMetrics metrics) {
        Owner owner = owner(user);
        BizAiAgentRun running = requireRunning(owner, runId);
        allowedAgentType(owner, running.getAgentType());
        LocalDateTime completedAt = LocalDateTime.now();

        BizAiAgentRun patch = completionPatch(running, completedAt);
        patch.setStatus(degraded ? "DEGRADED" : "SUCCEEDED");
        patch.setDegraded(degraded);
        patch.setResultJson(jsonCodec.writeAgentResult(result, orchestration));
        patch.setToolTraceJson(jsonCodec.writeToolTrace(trace == null ? List.of() : trace));
        patch.setSummary(nullableBoundedText(summary, 512));
        applyMetrics(patch, metrics);
        TrajectoryRecord trajectoryRecord = applyGraphFields(patch, runId, running, graphId, trajectory);
        updateRunningWithMetricsFallback(owner, runId, patch, metrics);
        mirrorAfterCommit(trajectoryRecord);
    }

    @Transactional
    public void fail(
            SecurityUser user,
            long runId,
            RuntimeException error,
            List<AiAgentToolTrace> trace) {
        if (error == null) {
            throw new BusinessException("Agent 失败原因不能为空");
        }
        fail(user, runId, error.getClass().getSimpleName(), error.getMessage(), trace);
    }

    /**
     * Persists a controlled failure category without exposing provider,
     * mapper, request, or stack-trace details to Agent history.
     */
    @Transactional
    public void fail(
            SecurityUser user,
            long runId,
            String errorType,
            String safeMessage,
            List<AiAgentToolTrace> trace) {
        fail(user, runId, errorType, safeMessage, trace, null, null);
    }

    /**
     * 失败终态：稳定域代码 + 受控文案，外加图身份与<strong>已经发生</strong>的脱敏轨迹。
     *
     * <p>图在执行中途抛出时，recorder 手里往往已经有 route/model/tool 事件；不写它们会丢掉
     * 这次失败唯一的可解释证据，因此失败路径同样把 recorder 的事件一次写入
     * {@code trajectory_json}。</p>
     */
    @Transactional
    public void fail(
            SecurityUser user,
            long runId,
            String errorType,
            String safeMessage,
            List<AiAgentToolTrace> trace,
            String graphId,
            List<AgentTrajectoryEvent> trajectory) {
        AgentRunMetrics pendingMetrics = PENDING_METRICS.get();
        PENDING_METRICS.remove();
        fail(user, runId, errorType, safeMessage, trace, graphId, trajectory, pendingMetrics);
    }

    /**
     * 失败终态（含 SPEC-03 聚合观测指标，同一条 terminal UPDATE；若缺列则自动降级重试）。
     */
    @Transactional
    public void fail(
            SecurityUser user,
            long runId,
            String errorType,
            String safeMessage,
            List<AiAgentToolTrace> trace,
            String graphId,
            List<AgentTrajectoryEvent> trajectory,
            AgentRunMetrics metrics) {
        Owner owner = owner(user);
        BizAiAgentRun running = requireRunning(owner, runId);
        allowedAgentType(owner, running.getAgentType());
        LocalDateTime completedAt = LocalDateTime.now();

        BizAiAgentRun patch = completionPatch(running, completedAt);
        patch.setStatus(FAILED);
        patch.setDegraded(false);
        patch.setToolTraceJson(jsonCodec.writeToolTrace(trace == null ? List.of() : trace));
        String boundedType = boundedText(errorType, 64, "AgentFailure")
                .replaceAll("[^A-Za-z0-9_:-]", "_");
        patch.setErrorType(boundedType);
        patch.setErrorMessage(nullableBoundedText(
                safeMessage == null || safeMessage.isBlank() ? "Agent 执行失败" : safeMessage, 512));
        applyMetrics(patch, metrics);
        TrajectoryRecord trajectoryRecord = applyGraphFields(patch, runId, running, graphId, trajectory);
        updateRunningWithMetricsFallback(owner, runId, patch, metrics);
        mirrorAfterCommit(trajectoryRecord);
    }

    @Transactional
    public AiAgentRunListResponse list(
            SecurityUser user,
            String agentType,
            int page,
            int pageSize) {
        return list(user, agentType, page, pageSize, null);
    }

    /**
     * 历史列表，并可按状态过滤（Task 16 的页面恢复读取）。
     *
     * <p><code>agentType + status=RUNNING + pageSize=1</code> 就是"当前身份最近一条仍在跑的运行"，
     * 页面重新进入时可以据此恢复活动任务。过滤条件在整个查询上与 owner（{@code user_id} +
     * {@code role_code}）<strong>并列</strong>，因此状态过滤不可能跨身份读；客户端也无法提供
     * owner——身份只来自 {@link SecurityUser}（{@code AiAgentRunController} 根本没有这样的入参）。</p>
     *
     * <p><b>列投影</b>：分页查询只取 {@link #SUMMARY_COLUMNS}，不再把 {@code trajectory_json}
     * （约 20 KB/行）随列表读回来。详情仍然完整读取（见 {@link #detail}）。</p>
     *
     * @param status {@code RUNNING}/{@code SUCCEEDED}/{@code DEGRADED}/{@code FAILED}；
     *               {@code null}/空串表示"不过滤状态"。非法值直接拒绝，绝不静默忽略
     */
    @Transactional
    public AiAgentRunListResponse list(
            SecurityUser user,
            String agentType,
            int page,
            int pageSize,
            String status) {
        Owner owner = owner(user);
        String normalizedAgentType = allowedAgentType(owner, agentType);
        String normalizedStatus = normalizeStatus(status);
        recoverStale(owner);
        int normalizedPage = Math.max(1, page);
        int normalizedPageSize = clamp(pageSize, 1, 50);
        Page<BizAiAgentRun> request = new Page<>(normalizedPage, normalizedPageSize);
        LambdaQueryWrapper<BizAiAgentRun> query = new LambdaQueryWrapper<BizAiAgentRun>()
                .select(SUMMARY_COLUMNS)
                .eq(BizAiAgentRun::getUserId, owner.userId())
                .eq(BizAiAgentRun::getRoleCode, owner.roleCode())
                .eq(BizAiAgentRun::getAgentType, normalizedAgentType);
        if (normalizedStatus != null) {
            query.eq(BizAiAgentRun::getStatus, normalizedStatus);
        }
        Page<BizAiAgentRun> result = mapper.selectPage(
                request,
                query.orderByDesc(BizAiAgentRun::getCreateTime)
                        .orderByDesc(BizAiAgentRun::getId));
        List<BizAiAgentRun> records = result == null || result.getRecords() == null
                ? List.of()
                : result.getRecords();
        List<AiAgentRunSummary> items = records.stream().map(this::summary).toList();
        return new AiAgentRunListResponse(
                items,
                result == null ? 0L : result.getTotal(),
                normalizedPage,
                normalizedPageSize);
    }

    /**
     * 历史详情：严格按当前用户 + 角色读取（{@link #ownerRun}），因此别人的运行、别的角色的运行
     * 都读不到（{@code Agent 运行不存在或无权访问}）。
     *
     * <p>读取前先 {@link #recoverStale}：过期的 {@code RUNNING} 会先收敛成 {@code FAILED}，
     * 于是页面拿到的永远不是一条会转到天荒地老的 {@code RUNNING}。</p>
     *
     * <p>旧历史行<strong>降级为空态而不是抛错</strong>：{@code graph_id}/{@code trajectory_json}
     * 为 {@code NULL} 时返回 {@code null} 与空列表；{@code result_json} 里没有 {@code delivery}/
     * {@code orchestration} 键时返回空串与 {@code null}。只有<em>存在但损坏</em>的 JSON 才报
     * {@code Agent 历史记录无法解析}。</p>
     */
    @Transactional
    public AiAgentRunDetail detail(SecurityUser user, Long runId) {
        Owner owner = owner(user);
        recoverStale(owner);
        BizAiAgentRun row = runId == null ? null : mapper.selectOne(ownerRun(owner, runId));
        if (row == null) {
            throw new BusinessException("Agent 运行不存在或无权访问");
        }
        allowedAgentType(owner, row.getAgentType());
        JsonNode request = jsonCodec.readTree(row.getRequestJson(), "Agent 历史记录");
        JsonNode result = jsonCodec.readTree(row.getResultJson(), "Agent 历史记录");
        List<AiAgentToolTrace> trace = readTrace(row.getToolTraceJson());
        return new AiAgentRunDetail(
                row.getId(),
                row.getAgentType(),
                row.getTitle(),
                row.getStatus(),
                Boolean.TRUE.equals(row.getDegraded()),
                request,
                result,
                trace,
                row.getSummary(),
                row.getErrorType(),
                row.getErrorMessage(),
                row.getStartedAt(),
                row.getCompletedAt(),
                row.getDurationMs() == null ? 0L : row.getDurationMs(),
                readDelivery(result),
                row.getGraphId(),
                readOrchestration(result),
                readTrajectory(row.getTrajectoryJson()),
                row.getModelName(),
                buildAdminModelAudit(owner, row));
    }

    private static void applyModelPin(BizAiAgentRun row, AgentModelRunPin modelPin) {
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

    private static AiAgentRunModelAudit buildAdminModelAudit(Owner owner, BizAiAgentRun row) {
        if (!"ADMIN".equals(owner.roleCode())) {
            return null;
        }
        if (row.getModelScopeCode() == null
                && row.getModelGlobalRevision() == null
                && row.getModelRoleRevision() == null
                && row.getModelBaseUrl() == null
                && row.getModelConfigSource() == null) {
            return null;
        }
        return new AiAgentRunModelAudit(
                row.getModelScopeCode(),
                row.getModelGlobalRevision(),
                row.getModelRoleRevision(),
                row.getModelBaseUrl(),
                row.getModelConfigSource());
    }

    private static String boundedNullable(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    /**
     * 删除一条历史运行（设计 §3-D6 / §5-W6）。
     *
     * <p><b>归属条件与读取逐字相同</b>：删除与"这行是不是你的"是同一条 {@code DELETE} 的 WHERE
     * 条件（{@code id + user_id + role_code}），因此没有"先查后删"的窗口，也不接受客户端传来的
     * 归属。删别人的行、删别的角色的行、删不存在的行都只影响 0 行，对外统一是读取的错误语义
     * （{@code Agent 运行不存在或无权访问}）。</p>
     *
     * <p><b>顺序是契约</b>：先 {@link #recoverStale} 把"进程已死、行却停在 {@code RUNNING}"的
     * 过期记录收敛成 {@code FAILED}，再判 {@link #isRunning}。反过来就有一个真 bug：残留的
     * {@code RUNNING} 行永远过不了活动闸门，又没有别的路径能把它变成终态，于是<strong>永远删不掉</strong>。
     * 收敛之后<em>真的</em>还在跑才拒绝，并且有自己的文案——与"不存在或无权访问"混用等于对用户撒谎。</p>
     *
     * @throws BusinessException 不存在 / 非本人 / 仍在运行
     */
    @Transactional
    public void delete(SecurityUser user, Long runId) {
        Owner owner = owner(user);
        recoverStale(owner);
        if (runId == null) {
            throw new BusinessException("Agent 运行不存在或无权访问");
        }
        if (isRunning(user, runId)) {
            throw new BusinessException("本次分析仍在进行中，无法删除");
        }
        if (mapper.delete(new LambdaQueryWrapper<BizAiAgentRun>()
                .eq(BizAiAgentRun::getId, runId)
                .eq(BizAiAgentRun::getUserId, owner.userId())
                .eq(BizAiAgentRun::getRoleCode, owner.roleCode())) != 1) {
            throw new BusinessException("Agent 运行不存在或无权访问");
        }
    }

    /**
     * 终态补丁里的图字段：{@code null} 表示"调用方不提供"，此时不写该列
     * （MyBatis-Plus 的默认 {@code NOT_NULL} 策略会跳过 null 字段），因此旧调用点不会把
     * 已经存在的轨迹/图 ID 清空。
     *
     * <p><b>轨迹经持久化缝编码</b>（Task 13）：{@code trajectory_json} 的载荷由
     * {@link TrajectoryRecorder#encode} 产生（裸脱敏数组），并写进这一条终态 {@code UPDATE}——
     * 因此"运行结束时轨迹还没落"的中间态依然不存在，数据库路径也仍然只有一个写入者。
     * 非事务性 sink（JSONL）不在这里写：它必须在 {@code UPDATE} 提交之后才写
     * （见 {@link #mirrorAfterCommit}）。</p>
     *
     * @return 交给 {@code UPDATE} 之后镜像的轨迹信封；{@code trajectory == null} 时为 {@code null}
     */
    private TrajectoryRecord applyGraphFields(BizAiAgentRun patch, long runId, BizAiAgentRun running,
                                              String graphId, List<AgentTrajectoryEvent> trajectory) {
        String resolvedGraphId = boundedGraphId(graphId);
        patch.setGraphId(resolvedGraphId);
        if (trajectory == null) {
            return null;
        }
        String recordGraphId = resolvedGraphId != null ? resolvedGraphId : running.getGraphId();
        TrajectoryRecord record = new TrajectoryRecord(runId,
                recordGraphId == null ? "" : recordGraphId,
                running.getRoleCode(), running.getAgentType(), patch.getStatus(),
                Boolean.TRUE.equals(patch.getDegraded()), trajectory);
        String payload = trajectoryRecorder.encode(record);
        // 契约是"空串表示不写该列"，但一个坏实现可能返回 null：这里按"没有载荷"处理，
        // 而不是让一次终态写入因为 NPE 失败。
        if (payload != null && !payload.isEmpty()) {
            patch.setTrajectoryJson(payload);
        }
        return record;
    }

    /**
     * 非事务性 sink 的写入时机：<strong>终态 {@code UPDATE} 提交之后</strong>。
     *
     * <p>为什么必须等到提交：JSONL 导出行是"这次运行发生过"的证据，而 {@code trajectory_json}
     * 只在条件 {@code UPDATE} 真的匹配到那一行时才落地。若在提交前写，一次匹配 0 行的终态写入
     * （运行已被收走/已结束）就会留下一条导出证据，读者再也分不清"这行有没有对应的运行记录"。
     * 事务同步不可用（无事务的嵌入式调用与单测）时立即写，语义与"没有事务可等"一致。</p>
     *
     * <p>残留的偏差仍然存在且被点名：事务在 {@code afterCommit} 之前失败（例如提交阶段连接断开）
     * 时不会有导出行；反过来 {@code afterCommit} 里的写入失败只记告警，不回滚已经提交的业务结果
     * ——这是旁路镜像的固有取舍。</p>
     */
    private void mirrorAfterCommit(TrajectoryRecord trajectory) {
        if (trajectory == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    trajectoryRecorder.mirror(trajectory);
                }
            });
            return;
        }
        trajectoryRecorder.mirror(trajectory);
    }

    private String boundedGraphId(String graphId) {
        String normalized = normalizeWhitespace(graphId);
        if (normalized.isEmpty()) {
            return null;
        }
        return normalized.length() <= MAX_GRAPH_ID_CHARS
                ? normalized : normalized.substring(0, MAX_GRAPH_ID_CHARS);
    }

    /** 交付物是 {@code result_json} 的字段（唯一权威来源），旧行没有它时是空串。 */
    private String readDelivery(JsonNode result) {
        if (result == null || !result.isObject()) {
            return "";
        }
        JsonNode delivery = result.get("delivery");
        return delivery == null || !delivery.isTextual() ? "" : delivery.asText();
    }

    /**
     * 编排摘要从结果 JSON 的 {@code orchestration} 键读回（设计 §8.3 把它写在同一条结果里）。
     * 旧行/失败行没有这个键，返回 {@code null}。
     */
    private AgentOrchestration readOrchestration(JsonNode result) {
        if (result == null || !result.isObject()) {
            return null;
        }
        JsonNode orchestration = result.get("orchestration");
        if (orchestration == null || !orchestration.isObject()) {
            return null;
        }
        return jsonCodec.readObject(orchestration, AgentOrchestration.class, "Agent 历史记录");
    }

    /**
     * 轨迹从 {@code trajectory_json} 绑回事件记录。{@code NULL}/空串（旧历史行）返回空列表。
     *
     * <p><b>裸数组合同的读侧（Task 13 carry-over）</b>：写入者只产生裸数组
     * （{@code DatabaseTrajectoryRecorder} 用 {@code AiHistoryJsonCodec.writeTrajectory}），
     * 但历史行/人工修补可能带来"存在却不是数组"的值。这种值<strong>降级成空轨迹</strong>而不是
     * 500 整条详情读路径：轨迹是可解释性增强，绝不该让一条运行记录变得不可读。
     * 数组内部的元素仍然按损坏处理（绝不返回半份轨迹）。</p>
     */
    private List<AgentTrajectoryEvent> readTrajectory(String json) {
        JsonNode tree = jsonCodec.readTree(json, "Agent 历史记录");
        if (tree == null || tree.isNull()) {
            return List.of();
        }
        if (!tree.isArray()) {
            return List.of();
        }
        List<AgentTrajectoryEvent> trajectory = new ArrayList<>();
        for (JsonNode item : tree) {
            if (!item.isObject()) {
                throw new BusinessException("Agent 历史记录无法解析");
            }
            AgentTrajectoryEvent event = jsonCodec.readObject(item, AgentTrajectoryEvent.class, "Agent 历史记录");
            if (event != null && !AgentTrajectoryEvent.SPAN.equals(event.event())) {
                trajectory.add(event);
            }
        }
        return List.copyOf(trajectory);
    }

    private void recoverStale(Owner owner) {
        // 先把已经存在的 RUNNING 行补上 graph_id（Task 16 carry-over 5）：服务端在建行之前就已经
        // 定好了图 ID，把它从请求摘要里读回来是"免费"的——不需要反推轨迹或结果。历史行
        // （Task 12 之前建的 RUNNING 行、崩溃残留行）因此不会以 graphId=null 的终态出现在详情里。
        //
        // 顺序很重要：本方法必须在下面的 FAILED 收敛之前跑。补写只认"仍然是 RUNNING"的行
        // （补写之后再收敛），若把两者对调，被收成 FAILED 的行就再也补不上图 ID。
        backfillStaleGraphIds(owner);

        LocalDateTime now = LocalDateTime.now();
        BizAiAgentRun patch = new BizAiAgentRun();
        patch.setStatus(FAILED);
        patch.setDegraded(false);
        patch.setErrorType(FAILURE_INTERRUPTED);
        patch.setErrorMessage(MESSAGE_INTERRUPTED);
        patch.setCompletedAt(now);
        patch.setUpdateTime(now);
        mapper.update(
                patch,
                new LambdaUpdateWrapper<BizAiAgentRun>()
                        .eq(BizAiAgentRun::getUserId, owner.userId())
                        .eq(BizAiAgentRun::getRoleCode, owner.roleCode())
                        .eq(BizAiAgentRun::getStatus, RUNNING)
                        .lt(BizAiAgentRun::getExpiresAt, now)
                        .setSql("duration_ms = TIMESTAMPDIFF(MICROSECOND, started_at, NOW(3)) / 1000"));
    }

    /**
     * 把当前身份下"仍是 {@code RUNNING}、已过期、且 {@code graph_id} 还是空"的行补上图 ID。
     *
     * <p>只读 {@code request_json}——它本来就是脱敏后的稳定请求摘要，且是图身份的唯一权威来源
     * （{@code persistedRequest} 写的 {@code graphId} 键）。补写按"同一个图 ID"分组，因此
     * 最多只发 {@code min(过期行数, 图数)} 条 {@code UPDATE}（生产上就是学生 1 + 角色 3，
     * 且正常情况下一条都不会发）。</p>
     *
     * <p><b>成本与界（fix round 1，Minor 7）</b>：本方法每次列表/详情读取都跑一次，代价是
     * 一条走既有 owner 索引的 {@code SELECT}（正常情况 0 行）。历史积压时它<em>没有</em> {@code LIMIT}：
     * 候选行会全部读进内存并按图分组，随后每张图一条 {@code ... id IN (...)} 的 {@code UPDATE}。
     * 这在"每人最多几百条陈旧行"的量级下是有意接受的（补写是一次性收敛：补过之后该行
     * {@code graph_id} 非空，就不再进入候选集），但如果这个人口将来长到数万行，应当在这里加
     * 分批（{@code LIMIT} + 循环）而不是继续无界读取。绝不为了"省一次读"把它挪到
     * {@link #recoverStale} 的 {@code FAILED} 收敛之后——那时行已经不是 {@code RUNNING}，
     * 补写条件就再也匹配不到了。</p>
     *
     * <p><b>不越权</b>：读取条件与写入条件都带 owner（{@code user_id} + {@code role_code}）
     * 与 {@code status=RUNNING}，且只碰 {@code graph_id IS NULL} 的行，因此它既读不到别人的行，
     * 也不会覆盖任何已经写好的图身份。</p>
     */
    private void backfillStaleGraphIds(Owner owner) {
        // 库比代码旧时（迁移 V20260916__agent_graph_trajectory.sql 没跑）这里会抛
        // BadSqlGrammarException，而本方法在 list/detail 的最前面被调用——于是四个角色的页面
        // 一挂载就 500。补写是尽力而为的增强，因此缺列只让它自己失效（见 #graphColumnsAvailable）。
        if (!graphColumnsAvailable) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        List<BizAiAgentRun> pending;
        try {
            pending = mapper.selectList(
                    new LambdaQueryWrapper<BizAiAgentRun>()
                            .select(BizAiAgentRun::getId, BizAiAgentRun::getRequestJson)
                            .eq(BizAiAgentRun::getUserId, owner.userId())
                            .eq(BizAiAgentRun::getRoleCode, owner.roleCode())
                            .eq(BizAiAgentRun::getStatus, RUNNING)
                            .isNull(BizAiAgentRun::getGraphId)
                            .lt(BizAiAgentRun::getExpiresAt, now));
        }
        catch (BadSqlGrammarException missingGraphColumn) {
            if (!graphColumnsAbsent(missingGraphColumn)) {
                throw missingGraphColumn;
            }
            graphColumnsAvailable = false;
            log.warn("ai_agent_run_backfill_disabled reason=graph_columns_missing"
                    + " migration=database/migrations/V20260916__agent_graph_trajectory.sql"
                    + " detail={}；补写本次及之后永久跳过（本进程内只探测一次），列表与详情照常返回",
                    missingGraphColumn.getMostSpecificCause().getMessage());
            return;
        }
        if (pending == null || pending.isEmpty()) {
            return;
        }
        Map<String, List<Long>> runIdsByGraph = new LinkedHashMap<>();
        for (BizAiAgentRun row : pending) {
            if (row == null || row.getId() == null) {
                continue;
            }
            String graphId = graphIdOf(row.getRequestJson());
            if (graphId != null) {
                runIdsByGraph.computeIfAbsent(graphId, ignored -> new ArrayList<>()).add(row.getId());
            }
        }
        runIdsByGraph.forEach((graphId, runIds) -> {
            BizAiAgentRun patch = new BizAiAgentRun();
            patch.setGraphId(graphId);
            mapper.update(
                    patch,
                    new LambdaUpdateWrapper<BizAiAgentRun>()
                            .in(BizAiAgentRun::getId, runIds)
                            .eq(BizAiAgentRun::getUserId, owner.userId())
                            .eq(BizAiAgentRun::getRoleCode, owner.roleCode())
                            .eq(BizAiAgentRun::getStatus, RUNNING)
                            .isNull(BizAiAgentRun::getGraphId));
        });
    }

    /**
     * 这是"图列不存在"（库落后于代码），还是别的 SQL 语法故障？
     *
     * <p>签名取得很窄，故意不写成 {@code DataAccessException} 一类的泛匹配：只有
     * <strong>直接 cause 就是 {@link SQLSyntaxErrorException}</strong>且文案是 MySQL 的
     * {@code Unknown column} 才算"缺列"。触发器、外键、约束名冲突这类 SQL 语法故障会带上别的
     * cause（或别的文案），它们是真问题，不该被永久静默掉。</p>
     *
     * <p>窄签名的价值在反向边界上：连接池/网络/超时一类非 schema 故障必须继续每次尝试，
     * 否则一次数据库抖动就会永久停掉补写，把瞬时故障变成静默的功能缺失。</p>
     */
    private static boolean graphColumnsAbsent(BadSqlGrammarException failure) {
        if (!(failure.getCause() instanceof SQLSyntaxErrorException cause)) {
            return false;
        }
        String message = cause.getMessage();
        return message != null && message.contains("Unknown column");
    }

    /**
     * 请求摘要里的图 ID（{@code STUDENT_REQUEST_KEYS}/{@code ROLE_REQUEST_KEYS} 都带这个键）。
     * 缺失、空串、类型不对或 JSON 损坏时返回 {@code null}——补写只会跳过，绝不猜一个图 ID 写进去。
     *
     * <p><strong>损坏的 JSON 同样只跳过，绝不抛出</strong>：补写发生在 {@link #recoverStale}
     * 的最前面，而 {@link #list} 与 {@link #detail} 都会调它，且 Task 16 之前"列表从不解析
     * {@code request_json}"。若让 {@code jsonCodec} 的"Agent 历史记录无法解析"逃出去，一条陈旧且
     * JSON 损坏的行就会把<em>整页历史</em>变成 400——而那恰好是补写最需要覆盖的人群
     * （Task 12 之前的孤儿 {@code RUNNING} 行）。补写是尽力而为的增强，绝不该让只读页面失败。</p>
     */
    private String graphIdOf(String requestJson) {
        JsonNode tree;
        try {
            tree = jsonCodec.readTree(requestJson, "Agent 历史记录");
        }
        catch (BusinessException unreadable) {
            return null;
        }
        if (tree == null || !tree.isObject()) {
            return null;
        }
        JsonNode graphId = tree.get("graphId");
        if (graphId == null || !graphId.isTextual() || graphId.asText().isBlank()) {
            return null;
        }
        return graphId.asText().trim();
    }

    /**
     * 状态过滤的规范化：{@code null}/空串表示"不过滤"；任何不在 {@link #STATUSES} 里的值都是
     * 边界错误（静默忽略会让页面把"非法状态"误读成"没有 RUNNING 行"）。
     */
    private String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!STATUSES.contains(normalized)) {
            throw new BusinessException("Agent 运行状态不受支持");
        }
        return normalized;
    }

    private BizAiAgentRun requireRunning(Owner owner, long runId) {
        BizAiAgentRun row = mapper.selectOne(ownerRun(owner, runId)
                .eq(BizAiAgentRun::getStatus, RUNNING));
        if (row == null) {
            throw new BusinessException("Agent 运行不存在或已结束");
        }
        return row;
    }

    private static void applyMetrics(BizAiAgentRun patch, AgentRunMetrics metrics) {
        if (metrics == null) {
            return;
        }
        patch.setQueueWaitMs(metrics.queueWaitMs());
        patch.setFirstFeedbackMs(metrics.firstFeedbackMs());
        patch.setLlmCalls(metrics.llmCalls());
        patch.setToolCalls(metrics.toolCalls());
        patch.setInputTokens(metrics.inputTokens());
        patch.setOutputTokens(metrics.outputTokens());
        patch.setCachedTokens(metrics.cachedTokens());
        patch.setUsageSource(boundedNullable(metrics.usageSource(), 16));
        patch.setDegradedReasonCode(boundedNullable(metrics.degradedReasonCode(), 64));
    }

    private static boolean hasAnyMetricField(BizAiAgentRun patch) {
        return patch.getQueuedAt() != null
                || patch.getQueueWaitMs() != null
                || patch.getFirstFeedbackMs() != null
                || patch.getLlmCalls() != null
                || patch.getToolCalls() != null
                || patch.getInputTokens() != null
                || patch.getOutputTokens() != null
                || patch.getCachedTokens() != null
                || patch.getUsageSource() != null
                || patch.getDegradedReasonCode() != null;
    }

    private static void clearMetrics(BizAiAgentRun patch) {
        patch.setQueuedAt(null);
        patch.setQueueWaitMs(null);
        patch.setFirstFeedbackMs(null);
        patch.setLlmCalls(null);
        patch.setToolCalls(null);
        patch.setInputTokens(null);
        patch.setOutputTokens(null);
        patch.setCachedTokens(null);
        patch.setUsageSource(null);
        patch.setDegradedReasonCode(null);
    }

    private void updateRunningWithMetricsFallback(Owner owner, long runId, BizAiAgentRun patch,
                                                  AgentRunMetrics metrics) {
        try {
            updateRunning(owner, runId, patch);
        } catch (BadSqlGrammarException missingMetricColumn) {
            if (!hasAnyMetricField(patch) || !graphColumnsAbsent(missingMetricColumn)) {
                throw missingMetricColumn;
            }
            log.warn("ai_agent_metrics_persist_fallback runId={} reason=metrics_columns_missing detail={}",
                    runId, missingMetricColumn.getMostSpecificCause().getMessage());
            clearMetrics(patch);
            updateRunning(owner, runId, patch);
        }
    }

    private void updateRunning(Owner owner, long runId, BizAiAgentRun patch) {
        if (mapper.update(
                patch,
                new LambdaUpdateWrapper<BizAiAgentRun>()
                        .eq(BizAiAgentRun::getId, runId)
                        .eq(BizAiAgentRun::getUserId, owner.userId())
                        .eq(BizAiAgentRun::getRoleCode, owner.roleCode())
                        .eq(BizAiAgentRun::getStatus, RUNNING)) != 1) {
            throw new BusinessException("Agent 运行不存在或已结束");
        }
    }

    private BizAiAgentRun completionPatch(BizAiAgentRun running, LocalDateTime completedAt) {
        BizAiAgentRun patch = new BizAiAgentRun();
        patch.setCompletedAt(completedAt);
        patch.setDurationMs(durationMillis(running.getStartedAt(), completedAt));
        patch.setUpdateTime(completedAt);
        return patch;
    }

    private long durationMillis(LocalDateTime startedAt, LocalDateTime completedAt) {
        if (startedAt == null) {
            return 0L;
        }
        return Math.max(0L, Duration.between(startedAt, completedAt).toMillis());
    }

    private LambdaQueryWrapper<BizAiAgentRun> ownerRun(Owner owner, long runId) {
        return new LambdaQueryWrapper<BizAiAgentRun>()
                .eq(BizAiAgentRun::getId, runId)
                .eq(BizAiAgentRun::getUserId, owner.userId())
                .eq(BizAiAgentRun::getRoleCode, owner.roleCode());
    }

    private AiAgentRunSummary summary(BizAiAgentRun row) {
        return new AiAgentRunSummary(
                row.getId(),
                row.getAgentType(),
                row.getTitle(),
                row.getStatus(),
                Boolean.TRUE.equals(row.getDegraded()),
                row.getSummary(),
                row.getStartedAt(),
                row.getCompletedAt(),
                row.getDurationMs() == null ? 0L : row.getDurationMs());
    }

    private List<AiAgentToolTrace> readTrace(String json) {
        JsonNode tree = jsonCodec.readTree(json, "Agent 历史记录");
        if (tree == null || tree.isNull()) {
            return List.of();
        }
        if (!tree.isArray()) {
            throw new BusinessException("Agent 历史记录无法解析");
        }
        List<AiAgentToolTrace> trace = new ArrayList<>();
        for (JsonNode item : tree) {
            if (!item.isObject()) {
                throw new BusinessException("Agent 历史记录无法解析");
            }
            trace.add(new AiAgentToolTrace(
                    nullableText(item.get("tool")),
                    nullableText(item.get("status")),
                    nullableText(item.get("error"))));
        }
        return List.copyOf(trace);
    }

    private String nullableText(JsonNode node) {
        return node == null || node.isNull() ? null : node.asText();
    }

    private Owner owner(SecurityUser user) {
        if (user == null || user.getId() == null
                || user.getRoleCode() == null || user.getRoleCode().isBlank()) {
            throw new BusinessException("用户身份无效");
        }
        return new Owner(user.getId(), user.getRoleCode().trim().toUpperCase(Locale.ROOT));
    }

    private String allowedAgentType(Owner owner, String agentType) {
        String normalized = agentType == null ? "" : agentType.trim().toUpperCase(Locale.ROOT);
        if (!normalized.equals(ROLE_AGENT.get(owner.roleCode()))) {
            throw new BusinessException("当前角色无权访问该 Agent 类型");
        }
        return normalized;
    }

    private String boundedText(String value, int maxCodePoints, String fallback) {
        String normalized = normalizeWhitespace(value);
        if (normalized.isEmpty()) {
            normalized = fallback;
        }
        int count = Math.min(maxCodePoints, normalized.codePointCount(0, normalized.length()));
        return normalized.substring(0, normalized.offsetByCodePoints(0, count));
    }

    private String nullableBoundedText(String value, int maxCodePoints) {
        if (value == null) {
            return null;
        }
        String normalized = normalizeWhitespace(value);
        int count = Math.min(maxCodePoints, normalized.codePointCount(0, normalized.length()));
        return normalized.substring(0, normalized.offsetByCodePoints(0, count));
    }

    private String normalizeWhitespace(String value) {
        return value == null ? "" : value.replaceAll("[\\r\\n\\t\\s]+", " ").trim();
    }

    private int clamp(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private record Owner(Long userId, String roleCode) {
    }
}
