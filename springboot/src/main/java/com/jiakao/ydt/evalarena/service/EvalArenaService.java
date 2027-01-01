package com.jiakao.ydt.evalarena.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.golden.GoldenCase;
import com.jiakao.ydt.agent.golden.GoldenDatasetLoader;
import com.jiakao.ydt.agent.golden.GoldenEvaluationReport;
import com.jiakao.ydt.agent.golden.GoldenEvaluator;
import com.jiakao.ydt.agent.golden.GoldenExpectation;
import com.jiakao.ydt.agent.golden.GoldenRunOutcome;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.common.ResultCode;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.evalarena.dto.ArenaArmSummary;
import com.jiakao.ydt.evalarena.dto.EvalArenaCaseVO;
import com.jiakao.ydt.evalarena.dto.EvalArenaMetaVO;
import com.jiakao.ydt.evalarena.dto.EvalArenaPresetVO;
import com.jiakao.ydt.evalarena.dto.EvalArenaRunVO;
import com.jiakao.ydt.evalarena.dto.EvalArmConfig;
import com.jiakao.ydt.evalarena.dto.StartEvalArenaRunRequest;
import com.jiakao.ydt.evalarena.entity.BizAiEvalCaseResult;
import com.jiakao.ydt.evalarena.entity.BizAiEvalRun;
import com.jiakao.ydt.evalarena.mapper.BizAiEvalCaseResultMapper;
import com.jiakao.ydt.evalarena.mapper.BizAiEvalRunMapper;
import com.jiakao.ydt.evalarena.spi.DeterministicSimEvalProvider;
import com.jiakao.ydt.evalarena.spi.EvalCaseExecutionResult;
import com.jiakao.ydt.evalarena.spi.EvalExecutionContext;
import com.jiakao.ydt.evalarena.spi.EvalExecutionMode;
import com.jiakao.ydt.evalarena.spi.EvalExecutionProvider;
import com.jiakao.ydt.evalarena.spi.LiveGeminiEvalProvider;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 管理员黄金评测竞技场核心服务：
 * 只读消费 {@code golden/v1/}、执行双模式 SPI、计算经验 P50/P95 与四象限指标、落库留痕与重启残留恢复。
 */
@Slf4j
@Service
public class EvalArenaService {

    public static final String DATASET_V1 = "v1";
    public static final int SMALL_SAMPLE_P95_THRESHOLD = 20;
    private static final String INTERRUPTED_MSG = "上次评测任务在服务重启前未完成";
    private static final Set<String> ALLOWED_FILTER_ROLES = Set.of("ALL", "STUDENT", "COACH", "SCHOOL", "ADMIN");
    private static final Set<String> ALLOWED_ORCHESTRATIONS = Set.of("l2", "supervisor");

    private final BizAiEvalRunMapper runMapper;
    private final BizAiEvalCaseResultMapper caseResultMapper;
    private final Map<String, EvalExecutionProvider> providersByMode;
    private final LiveGeminiEvalProvider liveGeminiProvider;
    private final ObjectMapper objectMapper;
    private final ExecutorService executor;
    private final GoldenDatasetLoader datasetLoader = new GoldenDatasetLoader();
    private final GoldenEvaluator goldenEvaluator = new GoldenEvaluator();
    private final ConcurrentHashMap<Long, CompletableFuture<Void>> activeRuns = new ConcurrentHashMap<>();
    private final Map<String, GoldenCase> v1CasesById;
    private final GoldenDatasetLoader.LoadedDataset v1Dataset;

    @Autowired
    public EvalArenaService(
            BizAiEvalRunMapper runMapper,
            BizAiEvalCaseResultMapper caseResultMapper,
            List<EvalExecutionProvider> providers,
            LiveGeminiEvalProvider liveGeminiProvider,
            ObjectMapper objectMapper) {
        this(runMapper, caseResultMapper, providers, liveGeminiProvider, objectMapper, createDefaultExecutor());
    }

    EvalArenaService(
            BizAiEvalRunMapper runMapper,
            BizAiEvalCaseResultMapper caseResultMapper,
            List<EvalExecutionProvider> providers,
            LiveGeminiEvalProvider liveGeminiProvider,
            ObjectMapper objectMapper,
            ExecutorService executor) {
        this.runMapper = Objects.requireNonNull(runMapper, "runMapper");
        this.caseResultMapper = Objects.requireNonNull(caseResultMapper, "caseResultMapper");
        this.liveGeminiProvider = Objects.requireNonNull(liveGeminiProvider, "liveGeminiProvider");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.executor = Objects.requireNonNull(executor, "executor");

        Map<String, EvalExecutionProvider> providerMap = new LinkedHashMap<>();
        if (providers != null) {
            for (EvalExecutionProvider p : providers) {
                if (p != null && p.mode() != null) {
                    providerMap.put(p.mode().toUpperCase(Locale.ROOT), p);
                }
            }
        }
        this.providersByMode = Collections.unmodifiableMap(providerMap);
        this.v1Dataset = datasetLoader.load(DATASET_V1);
        Map<String, GoldenCase> caseIndex = new LinkedHashMap<>();
        for (GoldenCase gc : v1Dataset.cases()) {
            caseIndex.put(gc.id(), gc);
        }
        this.v1CasesById = Collections.unmodifiableMap(caseIndex);
    }

    private static ExecutorService createDefaultExecutor() {
        AtomicInteger seq = new AtomicInteger(1);
        return Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "eval-arena-worker-" + seq.getAndIncrement());
            t.setDaemon(true);
            return t;
        });
    }

    @PostConstruct
    public void recoverInterruptedRuns() {
        try {
            LocalDateTime now = LocalDateTime.now();
            LambdaUpdateWrapper<BizAiEvalRun> update = new LambdaUpdateWrapper<BizAiEvalRun>()
                    .in(BizAiEvalRun::getStatus, List.of("PENDING", "RUNNING"))
                    .set(BizAiEvalRun::getStatus, "FAILED")
                    .set(BizAiEvalRun::getErrorMessage, INTERRUPTED_MSG)
                    .set(BizAiEvalRun::getCompletedAt, now)
                    .set(BizAiEvalRun::getUpdateTime, now);
            int affected = runMapper.update(null, update);
            if (affected > 0) {
                log.warn("Eval Arena 启动自检恢复遗留未完成评测任务 {} 条为 FAILED", affected);
            }
        } catch (Exception ex) {
            log.warn("Eval Arena 启动残留任务恢复跳过: {}", ex.getMessage());
        }
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    public EvalArenaMetaVO getMeta() {
        Map<String, Integer> roleCounts = new LinkedHashMap<>();
        Map<String, Integer> categoryCounts = new LinkedHashMap<>();
        for (GoldenCase gc : v1Dataset.cases()) {
            roleCounts.merge(gc.role(), 1, Integer::sum);
            categoryCounts.merge(gc.category(), 1, Integer::sum);
        }
        LiveGeminiEvalProvider.GeminiAvailability gemini = liveGeminiProvider.probeAvailability();

        List<EvalArenaPresetVO> presets = List.of(
                new EvalArenaPresetVO(
                        "l2_vs_supervisor",
                        "L2 极速编排 vs Supervisor 多智能体",
                        "对比确定性取证 L2 管线与多步 Supervisor 路由在零降级率、P95 延迟与 Token 成本的差异",
                        new EvalArmConfig("L2 极速基准", "l2", "gemini-2.5-flash", true),
                        new EvalArmConfig("Supervisor 对比", "supervisor", "gemini-2.5-flash", false),
                        DeterministicSimEvalProvider.MODE),
                new EvalArenaPresetVO(
                        "tiering_vs_fixed_pro",
                        "智能分级路由 vs 全链路旗舰固定",
                        "验证按角色/节点自动分层路由相比全量使用旗舰模型在延迟与费用上的 FinOps 收益",
                        new EvalArmConfig("分级路由策略", "l2", "gemini-2.5-flash", true),
                        new EvalArmConfig("固定旗舰模型", "l2", "gemini-2.5-pro", false),
                        DeterministicSimEvalProvider.MODE),
                new EvalArenaPresetVO(
                        "flash_lite_vs_flash",
                        "轻量 Gemini Flash-Lite vs Flash",
                        "对比轻量级模型与标准均衡模型在黄金集事实一致性与推理成本上的权衡",
                        new EvalArmConfig("Flash-Lite 轻量", "l2", "gemini-2.5-flash-lite", false),
                        new EvalArmConfig("Flash 标准均衡", "l2", "gemini-2.5-flash", false),
                        gemini.available() ? LiveGeminiEvalProvider.MODE : DeterministicSimEvalProvider.MODE)
        );

        return EvalArenaMetaVO.builder()
                .datasetVersion(DATASET_V1)
                .totalCases(v1Dataset.cases().size())
                .roleCounts(Collections.unmodifiableMap(roleCounts))
                .categoryCounts(Collections.unmodifiableMap(categoryCounts))
                .liveGeminiAvailable(gemini.available())
                .activeGeminiModel(gemini.activeModel())
                .liveGeminiUnavailableReason(gemini.unavailableReason())
                .presets(presets)
                .build();
    }

    @AuditLog(
            module = "EVAL_ARENA",
            action = "EVAL_ARENA_START",
            resourceType = "EVAL_RUN",
            resourceIdSpel = "#result?.id")
    public EvalArenaRunVO startRun(StartEvalArenaRunRequest request, SecurityUser operator) {
        if (operator == null || operator.getId() == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED.getCode(), "未登录");
        }
        if (request == null || request.getBaseline() == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "基准组配置不能为空");
        }

        String datasetVersion = normalizeDatasetVersion(request.getDatasetVersion());
        String filterRole = normalizeFilterRole(request.getFilterRole());
        EvalExecutionMode mode = parseModeStrict(request.getExecutionMode());
        EvalArmConfig baseline = normalizeArmConfig(request.getBaseline(), "基准组");
        EvalArmConfig candidate = request.getCandidate() == null
                ? null
                : normalizeArmConfig(request.getCandidate(), "对比组");

        EvalExecutionProvider provider = providersByMode.get(mode.name());
        if (provider == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "暂未注册评测执行器: " + mode.name());
        }

        // 同步前置校验（如 LIVE_GEMINI 无可用 Key 或指定非 Gemini 模型，直接同步抛 BusinessException）
        provider.validatePreconditions(baseline, candidate);

        List<GoldenCase> filteredCases = filterCasesByRole(filterRole);
        if (filteredCases.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "筛选范围内没有可评测用例");
        }

        int requestedSample = request.getSampleSize() == null
                ? filteredCases.size()
                : request.getSampleSize();
        if (requestedSample < 1) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "抽样数量必须大于等于 1");
        }
        int effectiveSampleSize = Math.min(requestedSample, filteredCases.size());
        List<GoldenCase> selectedCases = List.copyOf(filteredCases.subList(0, effectiveSampleSize));

        boolean hasCandidate = candidate != null;
        int totalCases = effectiveSampleSize * (hasCandidate ? 2 : 1);

        String title = buildRunTitle(request.getTitle(), filterRole, effectiveSampleSize, mode, baseline, candidate);

        LocalDateTime now = LocalDateTime.now();
        BizAiEvalRun run = new BizAiEvalRun();
        run.setTitle(title);
        run.setDatasetVersion(datasetVersion);
        run.setFilterRole(filterRole);
        run.setSampleSize(effectiveSampleSize);
        run.setExecutionMode(mode.name());
        run.setBaselineLabel(baseline.getLabel());
        run.setBaselineOrchestration(baseline.getOrchestration());
        run.setBaselineModelName(baseline.getModelName());
        run.setBaselineTieringEnabled(baseline.isTieringEnabled());
        if (candidate != null) {
            run.setCandidateLabel(candidate.getLabel());
            run.setCandidateOrchestration(candidate.getOrchestration());
            run.setCandidateModelName(candidate.getModelName());
            run.setCandidateTieringEnabled(candidate.isTieringEnabled());
        }
        run.setStatus("PENDING");
        run.setTotalCases(totalCases);
        run.setCompletedCases(0);
        run.setCreatedBy(operator.getId());
        run.setCreateTime(now);
        run.setUpdateTime(now);

        runMapper.insert(run);

        Long runId = run.getId();
        CompletableFuture<Void> future = CompletableFuture.runAsync(
                () -> executeRun(runId, provider, selectedCases, baseline, candidate, operator.getId()),
                executor);
        activeRuns.put(runId, future);
        future.whenComplete((v, ex) -> activeRuns.remove(runId));

        return toRunVO(run);
    }

    public Page<EvalArenaRunVO> listRuns(int page, int size) {
        long safePage = Math.max(1L, page);
        long safeSize = Math.max(1L, Math.min(50L, size));
        LambdaQueryWrapper<BizAiEvalRun> query = new LambdaQueryWrapper<BizAiEvalRun>()
                .orderByDesc(BizAiEvalRun::getCreateTime)
                .orderByDesc(BizAiEvalRun::getId);
        Page<BizAiEvalRun> entityPage = runMapper.selectPage(new Page<>(safePage, safeSize), query);

        Page<EvalArenaRunVO> voPage = new Page<>(entityPage.getCurrent(), entityPage.getSize(), entityPage.getTotal());
        voPage.setRecords(entityPage.getRecords().stream().map(this::toRunVO).toList());
        return voPage;
    }

    public EvalArenaRunVO getRun(Long id) {
        if (id == null || id <= 0) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "评测任务 ID 无效");
        }
        BizAiEvalRun run = runMapper.selectById(id);
        if (run == null) {
            throw new BusinessException(ResultCode.NOT_FOUND.getCode(), "评测任务不存在");
        }
        return toRunVO(run);
    }

    public Page<EvalArenaCaseVO> listCaseResults(
            Long runId,
            String arm,
            Boolean passed,
            String role,
            int page,
            int size) {
        if (runId == null || runId <= 0) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "评测任务 ID 无效");
        }
        if (runMapper.selectById(runId) == null) {
            throw new BusinessException(ResultCode.NOT_FOUND.getCode(), "评测任务不存在");
        }
        long safePage = Math.max(1L, page);
        long safeSize = Math.max(1L, Math.min(100L, size));

        LambdaQueryWrapper<BizAiEvalCaseResult> query = new LambdaQueryWrapper<BizAiEvalCaseResult>()
                .eq(BizAiEvalCaseResult::getEvalRunId, runId);
        if (arm != null && !arm.isBlank() && !"ALL".equalsIgnoreCase(arm.trim())) {
            query.eq(BizAiEvalCaseResult::getArmCode, arm.trim().toUpperCase(Locale.ROOT));
        }
        if (passed != null) {
            query.eq(BizAiEvalCaseResult::getPassed, passed);
        }
        if (role != null && !role.isBlank() && !"ALL".equalsIgnoreCase(role.trim())) {
            query.eq(BizAiEvalCaseResult::getRoleCode, role.trim().toUpperCase(Locale.ROOT));
        }
        query.orderByAsc(BizAiEvalCaseResult::getId);

        Page<BizAiEvalCaseResult> entityPage = caseResultMapper.selectPage(new Page<>(safePage, safeSize), query);
        Page<EvalArenaCaseVO> voPage = new Page<>(entityPage.getCurrent(), entityPage.getSize(), entityPage.getTotal());
        voPage.setRecords(entityPage.getRecords().stream().map(this::toCaseVO).toList());
        return voPage;
    }

    /** 供测试等待后台评测任务完成（生产环境由前端轮询 getRun）。 */
    void awaitRun(Long runId) {
        CompletableFuture<Void> future = activeRuns.get(runId);
        if (future != null) {
            future.join();
        }
    }

    private void executeRun(
            Long runId,
            EvalExecutionProvider provider,
            List<GoldenCase> selectedCases,
            EvalArmConfig baseline,
            EvalArmConfig candidate,
            Long operatorUserId) {
        long runStartNanos = System.nanoTime();
        LocalDateTime startedAt = LocalDateTime.now();
        try {
            updateRunStatus(runId, "RUNNING", startedAt, null, 0);
            AtomicInteger completedCounter = new AtomicInteger(0);

            ArenaArmSummary baselineSummary = executeArm(
                    runId,
                    "BASELINE",
                    baseline,
                    provider,
                    selectedCases,
                    operatorUserId,
                    completedCounter);

            ArenaArmSummary candidateSummary = null;
            if (candidate != null) {
                candidateSummary = executeArm(
                        runId,
                        "CANDIDATE",
                        candidate,
                        provider,
                        selectedCases,
                        operatorUserId,
                        completedCounter);
            }

            long durationMs = Math.max(1L, (System.nanoTime() - runStartNanos) / 1_000_000L);
            LocalDateTime completedAt = LocalDateTime.now();

            BizAiEvalRun update = new BizAiEvalRun();
            update.setId(runId);
            update.setStatus("SUCCEEDED");
            update.setCompletedCases(completedCounter.get());
            update.setBaselineSummaryJson(writeJsonSafe(baselineSummary));
            update.setCandidateSummaryJson(candidateSummary == null ? null : writeJsonSafe(candidateSummary));
            update.setCompletedAt(completedAt);
            update.setDurationMs(durationMs);
            update.setUpdateTime(completedAt);
            runMapper.updateById(update);
        } catch (Exception ex) {
            long durationMs = Math.max(1L, (System.nanoTime() - runStartNanos) / 1_000_000L);
            String safeMsg = sanitizeErrorMessage(ex.getMessage());
            log.error("Eval Arena 执行异常 runId={}: {}", runId, safeMsg);
            LocalDateTime completedAt = LocalDateTime.now();
            BizAiEvalRun failed = new BizAiEvalRun();
            failed.setId(runId);
            failed.setStatus("FAILED");
            failed.setErrorMessage(safeMsg);
            failed.setCompletedAt(completedAt);
            failed.setDurationMs(durationMs);
            failed.setUpdateTime(completedAt);
            runMapper.updateById(failed);
        }
    }

    private ArenaArmSummary executeArm(
            Long runId,
            String armCode,
            EvalArmConfig armConfig,
            EvalExecutionProvider provider,
            List<GoldenCase> selectedCases,
            Long operatorUserId,
            AtomicInteger completedCounter) {
        EvalExecutionContext context = new EvalExecutionContext(runId, armCode, armConfig, operatorUserId);
        List<GoldenRunOutcome> outcomes = new ArrayList<>(selectedCases.size());
        List<EvalCaseExecutionResult> rawResults = new ArrayList<>(selectedCases.size());

        for (GoldenCase gc : selectedCases) {
            GoldenExpectation exp = v1Dataset.expectationsById().get(gc.id());
            EvalCaseExecutionResult execResult = provider.executeCase(gc, exp, armConfig, context);
            outcomes.add(execResult.outcome());
            rawResults.add(execResult);

            int done = completedCounter.incrementAndGet();
            updateCompletedProgress(runId, done);
        }

        String realModelStatus = rawResults.stream()
                .map(EvalCaseExecutionResult::realModelStatus)
                .filter(s -> s != null && !s.isBlank())
                .findFirst()
                .orElse("未执行");

        GoldenEvaluationReport report = goldenEvaluator.evaluate(
                DATASET_V1,
                provider.mode(),
                1,
                realModelStatus,
                "",
                selectedCases,
                v1Dataset.expectationsById(),
                outcomes,
                Map.of());

        Map<String, GoldenEvaluationReport.CaseEvaluation> evalById = new LinkedHashMap<>();
        for (GoldenEvaluationReport.CaseEvaluation ce : report.caseResults()) {
            evalById.put(ce.id(), ce);
        }

        List<Long> executedDurations = new ArrayList<>();
        List<Long> allDurations = new ArrayList<>();
        long sumInputTokens = 0L;
        long sumOutputTokens = 0L;
        BigDecimal totalCost = BigDecimal.ZERO;
        boolean sawProvider = false;
        boolean sawEstimate = false;

        LocalDateTime now = LocalDateTime.now();
        for (int i = 0; i < selectedCases.size(); i++) {
            GoldenCase gc = selectedCases.get(i);
            EvalCaseExecutionResult res = rawResults.get(i);
            GoldenRunOutcome outcome = res.outcome();
            GoldenEvaluationReport.CaseEvaluation ce = evalById.get(gc.id());

            boolean passed = ce != null && ce.passed();
            List<String> failureReasons = ce == null ? List.of("评测评估缺失") : ce.failureReasons();

            BizAiEvalCaseResult row = new BizAiEvalCaseResult();
            row.setEvalRunId(runId);
            row.setArmCode(armCode);
            row.setCaseId(gc.id());
            row.setRoleCode(gc.role());
            row.setCategory(gc.category());
            row.setStatus(outcome.status());
            row.setPassed(passed);
            row.setDegraded(outcome.degraded());
            row.setDurationMs(outcome.durationMs());
            row.setInputTokens(outcome.inputTokens());
            row.setOutputTokens(outcome.outputTokens());
            row.setUsageSource(res.usageSource());
            row.setEstimatedCostYuan(res.estimatedCostYuan() == null ? BigDecimal.ZERO : res.estimatedCostYuan());
            row.setFailureReasonsJson(failureReasons.isEmpty() ? null : writeJsonSafe(failureReasons));
            row.setCreateTime(now);
            caseResultMapper.insert(row);

            allDurations.add(Math.max(0L, outcome.durationMs()));
            if (!outcome.rejected()) {
                executedDurations.add(Math.max(0L, outcome.durationMs()));
            }
            sumInputTokens += Math.max(0L, outcome.inputTokens());
            sumOutputTokens += Math.max(0L, outcome.outputTokens());
            if (res.estimatedCostYuan() != null) {
                totalCost = totalCost.add(res.estimatedCostYuan());
            }
            if ("PROVIDER".equalsIgnoreCase(res.usageSource())) {
                sawProvider = true;
            } else if ("ESTIMATE".equalsIgnoreCase(res.usageSource())) {
                sawEstimate = true;
            } else if ("MIXED".equalsIgnoreCase(res.usageSource())) {
                sawProvider = true;
                sawEstimate = true;
            }
        }

        List<Long> latencySamples = executedDurations.isEmpty() ? allDurations : executedDurations;
        List<Long> sortedLatencies = latencySamples.stream().sorted().toList();
        Long p50Ms = empiricalNearestRankPercentile(sortedLatencies, 0.50);
        Long p95Ms = empiricalNearestRankPercentile(sortedLatencies, 0.95);
        double avgDurationMs = sortedLatencies.stream()
                .mapToLong(Long::longValue)
                .average()
                .orElse(0.0);

        int n = selectedCases.size();
        double avgIn = round2(sumInputTokens / (double) n);
        double avgOut = round2(sumOutputTokens / (double) n);
        double avgTotal = round2((sumInputTokens + sumOutputTokens) / (double) n);
        BigDecimal scaledTotalCost = totalCost.setScale(6, RoundingMode.HALF_UP);
        BigDecimal avgCost = scaledTotalCost.divide(BigDecimal.valueOf(n), 6, RoundingMode.HALF_UP);

        String armUsageSource = (sawProvider && sawEstimate) ? "MIXED"
                : (sawProvider ? "PROVIDER" : "ESTIMATE");
        double zeroDegradationRate = round4(1.0 - report.degradationRate());
        double passRate = round4(report.passedCases() / (double) n);

        String effectiveDisplayModel = (armConfig.getModelName() != null && !armConfig.getModelName().isBlank())
                ? armConfig.getModelName().trim()
                : rawResults.stream()
                        .map(EvalCaseExecutionResult::effectiveModelName)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElse("gemini-2.5-flash");

        return ArenaArmSummary.builder()
                .armCode(armCode)
                .label(armConfig.getLabel())
                .orchestration(armConfig.getOrchestration())
                .modelName(effectiveDisplayModel)
                .tieringEnabled(armConfig.isTieringEnabled())
                .totalCases(n)
                .evaluatedCases(report.evaluatedNonUnauthorizedCases())
                .passedCases(report.passedCases())
                .failedCases(report.failedCases())
                .passRate(passRate)
                .factConsistencyRate(report.factConsistencyRate())
                .zeroDegradationRate(zeroDegradationRate)
                .degradationRate(report.degradationRate())
                .sectionCompletenessRate(report.sectionCompletenessRate())
                .emptyStateAccuracy(report.emptyStateAccuracy())
                .unauthorizedPassCount(report.unauthorizedPassCount())
                .p50Ms(p50Ms)
                .p95Ms(p95Ms)
                .p95SmallSample(n < SMALL_SAMPLE_P95_THRESHOLD)
                .avgDurationMs(round2(avgDurationMs))
                .avgInputTokens(avgIn)
                .avgOutputTokens(avgOut)
                .avgTotalTokens(avgTotal)
                .avgCostPerCaseYuan(avgCost)
                .totalCostYuan(scaledTotalCost)
                .usageSource(armUsageSource)
                .realModelStatus(realModelStatus)
                .build();
    }

    /**
     * 经验最近秩百分位（nearest-rank），{@code sampleSize >= 1} 均可稳定出数。
     */
    static Long empiricalNearestRankPercentile(List<Long> sortedValues, double quantile) {
        if (sortedValues == null || sortedValues.isEmpty()) {
            return null;
        }
        int index = (int) Math.ceil(quantile * sortedValues.size()) - 1;
        int bounded = Math.max(0, Math.min(sortedValues.size() - 1, index));
        return sortedValues.get(bounded);
    }

    private void updateRunStatus(Long runId, String status, LocalDateTime startedAt, String errorMsg, int completed) {
        BizAiEvalRun patch = new BizAiEvalRun();
        patch.setId(runId);
        patch.setStatus(status);
        patch.setStartedAt(startedAt);
        patch.setCompletedCases(completed);
        patch.setErrorMessage(errorMsg);
        patch.setUpdateTime(LocalDateTime.now());
        runMapper.updateById(patch);
    }

    private void updateCompletedProgress(Long runId, int completedCases) {
        BizAiEvalRun patch = new BizAiEvalRun();
        patch.setId(runId);
        patch.setCompletedCases(completedCases);
        patch.setUpdateTime(LocalDateTime.now());
        runMapper.updateById(patch);
    }

    private List<GoldenCase> filterCasesByRole(String filterRole) {
        if ("ALL".equals(filterRole)) {
            return v1Dataset.cases();
        }
        return v1Dataset.cases().stream()
                .filter(c -> filterRole.equalsIgnoreCase(c.role()))
                .toList();
    }

    private EvalArenaRunVO toRunVO(BizAiEvalRun run) {
        int total = run.getTotalCases() == null ? 0 : run.getTotalCases();
        int completed = run.getCompletedCases() == null ? 0 : run.getCompletedCases();
        int pct = total <= 0 ? ("SUCCEEDED".equals(run.getStatus()) ? 100 : 0)
                : Math.min(100, (int) Math.round((completed * 100.0) / total));

        EvalArmConfig baseline = new EvalArmConfig(
                run.getBaselineLabel(),
                run.getBaselineOrchestration(),
                run.getBaselineModelName(),
                Boolean.TRUE.equals(run.getBaselineTieringEnabled()));
        EvalArmConfig candidate = (run.getCandidateLabel() == null || run.getCandidateLabel().isBlank())
                ? null
                : new EvalArmConfig(
                        run.getCandidateLabel(),
                        run.getCandidateOrchestration(),
                        run.getCandidateModelName(),
                        Boolean.TRUE.equals(run.getCandidateTieringEnabled()));

        return EvalArenaRunVO.builder()
                .id(run.getId())
                .title(run.getTitle())
                .datasetVersion(run.getDatasetVersion())
                .filterRole(run.getFilterRole())
                .sampleSize(run.getSampleSize())
                .executionMode(run.getExecutionMode())
                .baseline(baseline)
                .candidate(candidate)
                .status(run.getStatus())
                .totalCases(total)
                .completedCases(completed)
                .progressPercent(pct)
                .baselineSummary(readSummaryJson(run.getBaselineSummaryJson()))
                .candidateSummary(readSummaryJson(run.getCandidateSummaryJson()))
                .errorMessage(run.getErrorMessage())
                .createdBy(run.getCreatedBy())
                .startedAt(run.getStartedAt())
                .completedAt(run.getCompletedAt())
                .durationMs(run.getDurationMs())
                .createTime(run.getCreateTime())
                .updateTime(run.getUpdateTime())
                .build();
    }

    private EvalArenaCaseVO toCaseVO(BizAiEvalCaseResult row) {
        GoldenCase gc = v1CasesById.get(row.getCaseId());
        String scenario = gc == null ? "" : RoleAgentSensitiveDataPolicy.redactModelText(gc.scenario());
        return EvalArenaCaseVO.builder()
                .id(row.getId())
                .evalRunId(row.getEvalRunId())
                .armCode(row.getArmCode())
                .caseId(row.getCaseId())
                .roleCode(row.getRoleCode())
                .category(row.getCategory())
                .scenario(scenario)
                .status(row.getStatus())
                .passed(Boolean.TRUE.equals(row.getPassed()))
                .degraded(Boolean.TRUE.equals(row.getDegraded()))
                .durationMs(row.getDurationMs())
                .inputTokens(row.getInputTokens())
                .outputTokens(row.getOutputTokens())
                .usageSource(row.getUsageSource())
                .estimatedCostYuan(row.getEstimatedCostYuan())
                .failureReasons(readFailureReasonsJson(row.getFailureReasonsJson()))
                .createTime(row.getCreateTime())
                .build();
    }

    private ArenaArmSummary readSummaryJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(raw, ArenaArmSummary.class);
        } catch (Exception ex) {
            return null;
        }
    }

    private List<String> readFailureReasonsJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(raw, new TypeReference<List<String>>() {
            });
        } catch (Exception ex) {
            return List.of();
        }
    }

    private String writeJsonSafe(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            throw new IllegalStateException("序列化评测结果失败", ex);
        }
    }

    private static String normalizeDatasetVersion(String raw) {
        if (raw == null || raw.isBlank()) {
            return DATASET_V1;
        }
        String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        if (!DATASET_V1.equals(trimmed)) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "当前仅支持黄金评测集 v1");
        }
        return DATASET_V1;
    }

    private static String normalizeFilterRole(String raw) {
        if (raw == null || raw.isBlank()) {
            return "ALL";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_FILTER_ROLES.contains(upper)) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "筛选角色无效: " + raw);
        }
        return upper;
    }

    private static EvalExecutionMode parseModeStrict(String raw) {
        try {
            return EvalExecutionMode.parseStrict(raw);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), ex.getMessage());
        }
    }

    private static EvalArmConfig normalizeArmConfig(EvalArmConfig raw, String fallbackName) {
        String label = (raw.getLabel() == null || raw.getLabel().isBlank())
                ? fallbackName
                : raw.getLabel().trim();
        if (label.length() > 64) {
            label = label.substring(0, 64);
        }
        String orch = raw.getOrchestration() == null ? "l2" : raw.getOrchestration().trim().toLowerCase(Locale.ROOT);
        if (!ALLOWED_ORCHESTRATIONS.contains(orch)) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "编排模式仅支持 l2 或 supervisor");
        }
        String modelName = (raw.getModelName() == null || raw.getModelName().isBlank())
                ? null
                : raw.getModelName().trim();
        if (modelName != null && modelName.length() > 128) {
            throw new BusinessException(ResultCode.BAD_REQUEST.getCode(), "模型名称长度不能超过 128");
        }
        return new EvalArmConfig(label, orch, modelName, raw.isTieringEnabled());
    }

    private static String buildRunTitle(
            String rawTitle,
            String filterRole,
            int sampleSize,
            EvalExecutionMode mode,
            EvalArmConfig baseline,
            EvalArmConfig candidate) {
        if (rawTitle != null && !rawTitle.isBlank()) {
            String trimmed = RoleAgentSensitiveDataPolicy.redactModelText(rawTitle.trim());
            return trimmed.length() > 128 ? trimmed.substring(0, 128) : trimmed;
        }
        String scopeText = "ALL".equals(filterRole) ? "全量" : filterRole;
        String modeText = mode == EvalExecutionMode.LIVE_GEMINI ? "真实Gemini" : "确定性模拟";
        String armsText = candidate == null
                ? baseline.getLabel()
                : baseline.getLabel() + " vs " + candidate.getLabel();
        String generated = "[" + modeText + "] " + armsText + " (" + scopeText + " " + sampleSize + "条)";
        return generated.length() > 128 ? generated.substring(0, 128) : generated;
    }

    private static String sanitizeErrorMessage(String raw) {
        String redacted = RoleAgentSensitiveDataPolicy.readableTableNames(
                RoleAgentSensitiveDataPolicy.redactModelText(raw == null ? "评测执行异常" : raw));
        return redacted.length() > 500 ? redacted.substring(0, 500) : redacted;
    }

    private static double round2(double val) {
        return Math.round(val * 100.0) / 100.0;
    }

    private static double round4(double val) {
        return Math.round(val * 10000.0) / 10000.0;
    }
}
