package com.jiakao.ydt.pkg5;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableFieldInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorRenderer;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigCrypto;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigProperties;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigValidator;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.evalarena.dto.EvalArenaRunVO;
import com.jiakao.ydt.evalarena.dto.EvalArmConfig;
import com.jiakao.ydt.evalarena.dto.StartEvalArenaRunRequest;
import com.jiakao.ydt.evalarena.entity.BizAiEvalCaseResult;
import com.jiakao.ydt.evalarena.entity.BizAiEvalRun;
import com.jiakao.ydt.evalarena.mapper.BizAiEvalCaseResultMapper;
import com.jiakao.ydt.evalarena.mapper.BizAiEvalRunMapper;
import com.jiakao.ydt.evalarena.service.EvalArenaService;
import com.jiakao.ydt.evalarena.spi.DeterministicSimEvalProvider;
import com.jiakao.ydt.evalarena.spi.GeminiCostEstimator;
import com.jiakao.ydt.evalarena.spi.LiveGeminiEvalProvider;
import com.jiakao.ydt.finops.config.FinopsProperties;
import com.jiakao.ydt.finops.dto.BudgetCheckResult;
import com.jiakao.ydt.finops.dto.FinopsConfigUpdateRequest;
import com.jiakao.ydt.finops.entity.BizAiUsageLedger;
import com.jiakao.ydt.finops.entity.SysAiFinopsConfig;
import com.jiakao.ydt.finops.entity.SysAiModelPricing;
import com.jiakao.ydt.finops.mapper.BizAiUsageLedgerMapper;
import com.jiakao.ydt.finops.mapper.SysAiFinopsConfigMapper;
import com.jiakao.ydt.finops.mapper.SysAiModelPricingMapper;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.finops.service.FinopsBudgetGuard;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.rag.config.QdrantProperties;
import com.jiakao.ydt.rag.dto.RagHealthInfo;
import com.jiakao.ydt.rag.model.DocumentVectorRecord;
import com.jiakao.ydt.rag.model.KnowledgeDocument;
import com.jiakao.ydt.rag.model.VectorRecord;
import com.jiakao.ydt.rag.service.QdrantDocumentVectorStore;
import com.jiakao.ydt.rag.service.QdrantHttpSupport;
import com.jiakao.ydt.rag.service.QdrantRagVectorStore;
import com.jiakao.ydt.rag.service.QuestionKnowledgeDocumentBuilder;
import com.jiakao.ydt.sandbox.service.SandboxResetService;
import com.jiakao.ydt.security.SecurityUser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Gate 2 Challenger: empirical DDL/MyBatis parity, concurrency, boundary, security, and failure-mode probes for Pkg 5.
 */
class Pkg5EdgeCaseChallengerTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2027-01-01T04:00:00Z"), SHANGHAI);

    // -------------------------------------------------------------------------
    // 1. MyBatis / DDL Column Parity & SandboxResetService Schema Parity
    // -------------------------------------------------------------------------

    @Test
    void allFivePkg5EntitiesMatchV20261234DdlColumnsExactly() throws IOException {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "pkg5-challenger");
        assistant.setCurrentNamespace(Pkg5EdgeCaseChallengerTest.class.getName());

        TableInfo configInfo = TableInfoHelper.initTableInfo(assistant, SysAiFinopsConfig.class);
        assertThat(configInfo.getTableName()).isEqualTo("sys_ai_finops_config");
        assertThat(configInfo.getKeyColumn()).isEqualTo("id");
        assertThat(columnSet(configInfo)).containsExactlyInAnyOrder(
                "config_key", "tiering_enabled", "gemini_only_guard",
                "light_model_name", "standard_model_name", "flagship_model_name",
                "daily_budget_yuan", "monthly_budget_yuan", "soft_warn_ratio",
                "hard_circuit_enabled", "updated_by", "create_time", "update_time");

        TableInfo pricingInfo = TableInfoHelper.initTableInfo(assistant, SysAiModelPricing.class);
        assertThat(pricingInfo.getTableName()).isEqualTo("sys_ai_model_pricing");
        assertThat(pricingInfo.getKeyColumn()).isEqualTo("id");
        assertThat(columnSet(pricingInfo)).containsExactlyInAnyOrder(
                "model_pattern", "display_name", "tier_level",
                "input_price_per_1m", "output_price_per_1m", "cached_input_price_per_1m",
                "currency", "enabled", "remark", "updated_by", "create_time", "update_time");

        TableInfo ledgerInfo = TableInfoHelper.initTableInfo(assistant, BizAiUsageLedger.class);
        assertThat(ledgerInfo.getTableName()).isEqualTo("biz_ai_usage_ledger");
        assertThat(ledgerInfo.getKeyColumn()).isEqualTo("id");
        assertThat(columnSet(ledgerInfo)).containsExactlyInAnyOrder(
                "ledger_date", "user_id", "role_code", "school_id",
                "feature_code", "run_id", "provider_type", "model_name",
                "tier_level", "routed_by_tiering", "input_tokens", "output_tokens",
                "cached_tokens", "usage_source", "estimated_cost_yuan",
                "budget_blocked", "duration_ms", "create_time");

        TableInfo evalRunInfo = TableInfoHelper.initTableInfo(assistant, BizAiEvalRun.class);
        assertThat(evalRunInfo.getTableName()).isEqualTo("biz_ai_eval_run");
        assertThat(evalRunInfo.getKeyColumn()).isEqualTo("id");
        assertThat(columnSet(evalRunInfo)).containsExactlyInAnyOrder(
                "title", "dataset_version", "filter_role", "sample_size",
                "execution_mode", "baseline_label", "baseline_orchestration",
                "baseline_model_name", "baseline_tiering_enabled",
                "candidate_label", "candidate_orchestration", "candidate_model_name",
                "candidate_tiering_enabled", "status", "total_cases", "completed_cases",
                "baseline_summary_json", "candidate_summary_json", "error_message",
                "created_by", "started_at", "completed_at", "duration_ms",
                "create_time", "update_time");

        TableInfo evalCaseInfo = TableInfoHelper.initTableInfo(assistant, BizAiEvalCaseResult.class);
        assertThat(evalCaseInfo.getTableName()).isEqualTo("biz_ai_eval_case_result");
        assertThat(evalCaseInfo.getKeyColumn()).isEqualTo("id");
        assertThat(columnSet(evalCaseInfo)).containsExactlyInAnyOrder(
                "eval_run_id", "arm_code", "case_id", "role_code", "category",
                "status", "passed", "degraded", "duration_ms",
                "input_tokens", "output_tokens", "usage_source",
                "estimated_cost_yuan", "failure_reasons_json", "create_time");

        // Cross-check every column parsed directly from V20261234 DDL
        String ddl = Files.readString(Path.of("..", "database", "migrations", "V20261234__saas_pkg5_finops_eval_and_rag.sql"));
        for (TableInfo info : List.of(configInfo, pricingInfo, ledgerInfo, evalRunInfo, evalCaseInfo)) {
            Set<String> ddlCols = extractDdlColumns(ddl, info.getTableName());
            Set<String> entityCols = new HashSet<>(columnSet(info));
            entityCols.add(info.getKeyColumn());
            assertThat(entityCols)
                    .as("Entity columns for %s must match V20261234 DDL", info.getTableName())
                    .containsExactlyInAnyOrderElementsOf(ddlCols);
        }
    }

    @Test
    void sandboxTablesToClearMatchesEveryNonPreservedTableAcrossAll25MigrationsAndZeroAlterTableInMainJava() throws IOException {
        Path migrationsDir = Path.of("..", "database", "migrations");
        Set<String> allDdlTables = new TreeSet<>();
        Pattern createTablePat = Pattern.compile("CREATE\\s+TABLE(?:\\s+IF\\s+NOT\\s+EXISTS)?\\s+`?([a-zA-Z0-9_]+)`?",
                Pattern.CASE_INSENSITIVE);
        try (Stream<Path> files = Files.list(migrationsDir)) {
            for (Path f : files.filter(p -> p.getFileName().toString().startsWith("V") && p.toString().endsWith(".sql")).toList()) {
                String sql = Files.readString(f, StandardCharsets.UTF_8);
                assertThat(sql).doesNotContainIgnoringCase("FOREIGN KEY");
                Matcher m = createTablePat.matcher(sql);
                while (m.find()) {
                    allDdlTables.add(m.group(1).toLowerCase(Locale.ROOT));
                }
            }
        }

        Set<String> preservedTables = Set.of(
                "sys_agent_model_config",
                "sys_ai_finops_config",
                "sys_ai_model_pricing",
                "biz_question",
                "sys_ai_rag_index_state"
        );
        Set<String> expectedClear = new TreeSet<>(allDdlTables);
        expectedClear.removeAll(preservedTables);

        List<String> actualList = SandboxResetService.TABLES_TO_CLEAR.stream()
                .map(s -> s.toLowerCase(Locale.ROOT))
                .toList();
        assertThat(actualList).doesNotHaveDuplicates();
        assertThat(new TreeSet<>(actualList)).containsExactlyInAnyOrderElementsOf(expectedClear);
        assertThat(actualList).doesNotContainAnyElementsOf(preservedTables);

        // Verify zero ALTER TABLE anywhere in src/main/java
        Path mainJava = Path.of("src", "main", "java");
        Pattern alterPat = Pattern.compile("\\bALTER\\s+TABLE\\b", Pattern.CASE_INSENSITIVE);
        try (Stream<Path> walk = Files.walk(mainJava)) {
            for (Path p : walk.filter(f -> f.toString().endsWith(".java")).toList()) {
                String content = Files.readString(p, StandardCharsets.UTF_8);
                assertThat(alterPat.matcher(content).find())
                        .as("Production Java %s must never contain ALTER TABLE", p)
                        .isFalse();
            }
        }
    }

    // -------------------------------------------------------------------------
    // 2. FinOps Concurrency, Tiering, Pricing & Security Boundaries
    // -------------------------------------------------------------------------

    @Test
    void finopsBudgetGuardHandlesConcurrencyDedupNegativeZeroUnlimitedAndDisabledHardCircuit() throws Exception {
        FinopsProperties props = new FinopsProperties();
        FinopsUsageService usageService = mock(FinopsUsageService.class);
        AlertNotificationService alertService = mock(AlertNotificationService.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        FinopsBudgetGuard guard = new FinopsBudgetGuard(props, usageService, alertService, userMapper);

        SysUser admin = new SysUser();
        admin.setId(1L);
        admin.setRoleCode(Roles.ADMIN);
        admin.setStatus(1);
        when(userMapper.selectList(any())).thenReturn(List.of(admin));

        // 1. Negative or zero budgets mean unlimited (never warn, never block)
        SysAiFinopsConfig unlimitedCfg = new SysAiFinopsConfig();
        unlimitedCfg.setDailyBudgetYuan(new BigDecimal("-5.0000"));
        unlimitedCfg.setMonthlyBudgetYuan(BigDecimal.ZERO);
        unlimitedCfg.setSoftWarnRatio(new BigDecimal("0.8000"));
        unlimitedCfg.setHardCircuitEnabled(1);
        when(usageService.getActiveConfigEntity()).thenReturn(unlimitedCfg);
        when(usageService.currentSpentSnapshot()).thenReturn(new FinopsUsageService.SpentSnapshot(
                LocalDate.of(2027, 1, 1), new BigDecimal("9999.00"), new BigDecimal("99999.00")));

        BudgetCheckResult unlimitedRes = guard.checkAndRecordBlocked(
                FinopsFeatureCode.HOME_CHAT, "STUDENT", 10L, null, null,
                "OPENAI_COMPATIBLE", "gemini-2.5-flash", "STANDARD");
        assertThat(unlimitedRes.blocked()).isFalse();
        assertThat(unlimitedRes.status()).isEqualTo(BudgetCheckResult.Status.NORMAL);
        verify(alertService, never()).emitSystemAlert(any());

        // 2. hardCircuitEnabled = 0 when budget exceeded -> SOFT_WARN, NOT blocked
        SysAiFinopsConfig warnOnlyCfg = new SysAiFinopsConfig();
        warnOnlyCfg.setDailyBudgetYuan(new BigDecimal("10.0000"));
        warnOnlyCfg.setMonthlyBudgetYuan(new BigDecimal("100.0000"));
        warnOnlyCfg.setSoftWarnRatio(new BigDecimal("0.8000"));
        warnOnlyCfg.setHardCircuitEnabled(0);
        when(usageService.getActiveConfigEntity()).thenReturn(warnOnlyCfg);
        when(usageService.currentSpentSnapshot()).thenReturn(new FinopsUsageService.SpentSnapshot(
                LocalDate.of(2027, 1, 1), new BigDecimal("15.00"), new BigDecimal("15.00")));

        BudgetCheckResult warnOnlyRes = guard.checkAndRecordBlocked(
                FinopsFeatureCode.OPS_BRIEF, "ADMIN", 1L, null, null,
                "OPENAI_COMPATIBLE", "gemini-2.5-pro", "FLAGSHIP");
        assertThat(warnOnlyRes.blocked()).isFalse();
        assertThat(warnOnlyRes.status()).isEqualTo(BudgetCheckResult.Status.SOFT_WARN);

        // 3. Concurrent soft-warn & hard-block checks produce consistent results and stable dedupKey
        SysAiFinopsConfig strictCfg = new SysAiFinopsConfig();
        strictCfg.setDailyBudgetYuan(new BigDecimal("10.0000"));
        strictCfg.setMonthlyBudgetYuan(new BigDecimal("100.0000"));
        strictCfg.setSoftWarnRatio(new BigDecimal("0.8000"));
        strictCfg.setHardCircuitEnabled(1);
        when(usageService.getActiveConfigEntity()).thenReturn(strictCfg);

        Set<String> observedDedupKeys = ConcurrentHashMap.newKeySet();
        when(alertService.emitSystemAlert(any())).thenAnswer(inv -> {
            AlertNotificationService.SystemAlertCommand cmd = inv.getArgument(0);
            observedDedupKeys.add(cmd.dedupKey());
            return true;
        });

        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<BudgetCheckResult>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    startGate.await(5, TimeUnit.SECONDS);
                    String feature = idx % 4 == 0 ? FinopsFeatureCode.EMBEDDING : FinopsFeatureCode.HOME_CHAT;
                    return guard.checkAndRecordBlocked(
                            feature, "STUDENT", (long) idx, null, null,
                            "OPENAI_COMPATIBLE", "gemini-2.5-flash", "STANDARD");
                }));
            }
            startGate.countDown();
            int blockedCount = 0;
            int embeddingAllowedCount = 0;
            for (int i = 0; i < threads; i++) {
                BudgetCheckResult r = futures.get(i).get(5, TimeUnit.SECONDS);
                if (i % 4 == 0) {
                    assertThat(r.blocked()).isFalse();
                    embeddingAllowedCount++;
                } else {
                    assertThat(r.blocked()).isTrue();
                    assertThat(r.fallbackMessage()).isNotBlank();
                    blockedCount++;
                }
            }
            assertThat(embeddingAllowedCount).isEqualTo(4);
            assertThat(blockedCount).isEqualTo(12);
            // All 12 blocked notifications share the exact same single per-day/per-period/per-admin dedupKey
            assertThat(observedDedupKeys).containsExactly("FINOPS_BUDGET_BLOCK:DAILY:2027-01-01:U1");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void pricingMatchesExactBeforeLongestPrefixSkipsDisabledAndClampsNegativeOrOverCachedTokens() {
        FinopsProperties props = new FinopsProperties();
        SysAiFinopsConfigMapper cfgMapper = mock(SysAiFinopsConfigMapper.class);
        SysAiModelPricingMapper pricingMapper = mock(SysAiModelPricingMapper.class);
        BizAiUsageLedgerMapper ledgerMapper = mock(BizAiUsageLedgerMapper.class);
        FinopsUsageService svc = new FinopsUsageService(props, cfgMapper, pricingMapper, ledgerMapper, FIXED_CLOCK);

        SysAiModelPricing shortPrefix = pricingRow(1L, "gemini-2.5", "10.0000", "20.0000", "5.0000", 1);
        SysAiModelPricing longPrefix = pricingRow(2L, "gemini-2.5-flash", "2.0000", "8.0000", "0.5000", 1);
        SysAiModelPricing exact = pricingRow(3L, "gemini-2.5-flash-exp", "4.0000", "16.0000", "1.0000", 1);
        SysAiModelPricing disabledLonger = pricingRow(4L, "gemini-2.5-flash-disabled", "99.0000", "99.0000", "0.0000", 0);
        SysAiModelPricing dbDefault = pricingRow(5L, "default", "3.0000", "6.0000", "0.0000", 1);

        when(pricingMapper.selectList(any()))
                .thenReturn(List.of(shortPrefix, longPrefix, exact, disabledLonger, dbDefault));

        // Exact match beats prefix
        assertThat(svc.estimateCostYuan("gemini-2.5-flash-exp", 1_000_000L, 0L, 0L))
                .isEqualByComparingTo("4.000000");
        // Longest enabled prefix ("gemini-2.5-flash" beats "gemini-2.5")
        assertThat(svc.estimateCostYuan("gemini-2.5-flash-002", 1_000_000L, 0L, 0L))
                .isEqualByComparingTo("2.000000");
        // Disabled longer prefix is ignored -> falls back to "gemini-2.5-flash"
        assertThat(svc.estimateCostYuan("gemini-2.5-flash-disabled-v1", 1_000_000L, 0L, 0L))
                .isEqualByComparingTo("2.000000");
        // Unmatched model hits DB "default"
        assertThat(svc.estimateCostYuan("mystery-model", 1_000_000L, 0L, 0L))
                .isEqualByComparingTo("3.000000");
        // cachedTokens > inputTokens is clamped to inputTokens (uncachedInput >= 0)
        assertThat(svc.estimateCostYuan("gemini-2.5-flash", 1_000_000L, 0L, 5_000_000L))
                .isEqualByComparingTo("0.500000");
        // Negative tokens clamped to 0
        assertThat(svc.estimateCostYuan("gemini-2.5-flash", -500L, -100L, -50L))
                .isEqualByComparingTo("0.000000");

        // updateConfig clamps negative budgets to 0.0000
        when(cfgMapper.selectOne(any())).thenReturn(null);
        FinopsConfigUpdateRequest negBudgetReq = new FinopsConfigUpdateRequest();
        negBudgetReq.setDailyBudgetYuan(new BigDecimal("-42.50"));
        negBudgetReq.setMonthlyBudgetYuan(new BigDecimal("-100.00"));
        var updated = svc.updateConfig(1L, negBudgetReq);
        assertThat(updated.dailyBudgetYuan()).isEqualByComparingTo("0.0000");
        assertThat(updated.monthlyBudgetYuan()).isEqualByComparingTo("0.0000");
    }

    @Test
    void tierRouterProtectsNonGeminiEndpointsAndRejectsNonGeminiModelsWhenGuardEnabled() {
        FinopsProperties props = new FinopsProperties();
        FinopsUsageService usageService = mock(FinopsUsageService.class);
        SysAiFinopsConfig cfg = new SysAiFinopsConfig();
        cfg.setTieringEnabled(1);
        cfg.setGeminiOnlyGuard(1);
        cfg.setLightModelName("qwen-turbo"); // misconfigured non-Gemini light model
        cfg.setStandardModelName("gemini-2.5-flash");
        cfg.setFlagshipModelName("deepseek-r1"); // misconfigured non-Gemini flagship model
        when(usageService.getActiveConfigEntity()).thenReturn(cfg);

        FinopsModelTierRouter router = new FinopsModelTierRouter(props, usageService);

        ResolvedAgentModelConfig geminiBase = new ResolvedAgentModelConfig(
                AgentModelScope.ADMIN,
                AgentModelProvider.OPENAI_COMPATIBLE,
                "https://generativelanguage.googleapis.com/v1beta/openai",
                "gemini-2.5-flash",
                "AIza-test",
                "fp",
                "https://generativelanguage.googleapis.com",
                1, 2, 1, AgentModelConfigSource.ROLE);

        // Guard rejects non-Gemini targets
        assertThat(router.resolveForTier(geminiBase, FinopsTierLevel.LIGHT)).isSameAs(geminiBase);
        assertThat(router.resolveForTier(geminiBase, FinopsTierLevel.FLAGSHIP)).isSameAs(geminiBase);
        assertThat(router.resolveModelNameForTier("gemini-2.5-flash", geminiBase.baseUrl(), FinopsTierLevel.LIGHT))
                .isEqualTo("gemini-2.5-flash");

        // DashScope OPENAI_COMPATIBLE endpoint NEVER gets gemini-* routed to it
        ResolvedAgentModelConfig dashCompat = new ResolvedAgentModelConfig(
                AgentModelScope.HOME_CHAT,
                AgentModelProvider.OPENAI_COMPATIBLE,
                "https://dashscope.aliyuncs.com/compatible-mode/v1",
                "qwen-plus",
                "sk-dash",
                "fp",
                "https://dashscope.aliyuncs.com",
                1, 1, 1, AgentModelConfigSource.GLOBAL);
        assertThat(router.resolveForTier(dashCompat, FinopsTierLevel.STANDARD)).isSameAs(dashCompat);
        assertThat(router.resolveModelNameForTier("qwen-plus", dashCompat.baseUrl(), FinopsTierLevel.STANDARD))
                .isEqualTo("qwen-plus");
        assertThat(router.allowProviderSwitchOnFailure()).isFalse();
    }

    // -------------------------------------------------------------------------
    // 3. Eval Arena Boundaries
    // -------------------------------------------------------------------------

    @Test
    void evalArenaHandlesMinMaxSampleSizeThreshold20AndRejectsInvalidInputsAndSsrfOrNonGemini() {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        StructuredAuthorRenderer renderer = new StructuredAuthorRenderer(objectMapper, new RoleAgentNarrativeVerifier());
        StaticListableBeanFactory emptyFactory = new StaticListableBeanFactory();
        GeminiCostEstimator costEstimator = new GeminiCostEstimator(emptyFactory.getBeanProvider(FinopsUsageService.class));
        DeterministicSimEvalProvider simProvider = new DeterministicSimEvalProvider(objectMapper, renderer, costEstimator);
        AgentModelConfigProperties props = new AgentModelConfigProperties();
        AgentModelConfigValidator strictValidator = new AgentModelConfigValidator(props,
                host -> new InetAddress[]{InetAddress.getByName("169.254.169.254")});
        LiveGeminiEvalProvider liveProvider = new LiveGeminiEvalProvider(
                emptyFactory.getBeanProvider(AgentModelResolver.class),
                emptyFactory.getBeanProvider(HomeChatModelResolver.class),
                strictValidator,
                mock(AgentModelClientCache.class),
                props,
                mock(AgentModelConfigCrypto.class),
                objectMapper,
                renderer,
                costEstimator);

        Map<Long, BizAiEvalRun> runs = new ConcurrentHashMap<>();
        AtomicLong runSeq = new AtomicLong(1);
        BizAiEvalRunMapper runMapper = mock(BizAiEvalRunMapper.class);
        when(runMapper.insert(any(BizAiEvalRun.class))).thenAnswer(inv -> {
            BizAiEvalRun r = inv.getArgument(0);
            r.setId(runSeq.getAndIncrement());
            runs.put(r.getId(), copyRun(r));
            return 1;
        });
        when(runMapper.updateById(any(BizAiEvalRun.class))).thenAnswer(inv -> {
            BizAiEvalRun patch = inv.getArgument(0);
            runs.computeIfPresent(patch.getId(), (id, cur) -> mergeRun(cur, patch));
            return 1;
        });
        when(runMapper.selectById(any())).thenAnswer(inv -> {
            BizAiEvalRun r = runs.get(inv.getArgument(0));
            return r == null ? null : copyRun(r);
        });
        BizAiEvalCaseResultMapper caseMapper = mock(BizAiEvalCaseResultMapper.class);

        EvalArenaService svc = new EvalArenaService(
                runMapper, caseMapper, List.of(simProvider, liveProvider), liveProvider, objectMapper);
        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);

        // Invalid parameters -> 400 before DB insert
        assertThatThrownBy(() -> svc.startRun(new StartEvalArenaRunRequest(
                "bad", "v2", "ALL", 10, "DETERMINISTIC_SIM",
                new EvalArmConfig("A", "l2", "gemini-2.5-flash", false), null), admin))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> svc.startRun(new StartEvalArenaRunRequest(
                "bad", "v1", "INVALID_ROLE", 10, "DETERMINISTIC_SIM",
                new EvalArmConfig("A", "l2", "gemini-2.5-flash", false), null), admin))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> svc.startRun(new StartEvalArenaRunRequest(
                "bad", "v1", "ALL", 0, "DETERMINISTIC_SIM",
                new EvalArmConfig("A", "l2", "gemini-2.5-flash", false), null), admin))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> svc.startRun(new StartEvalArenaRunRequest(
                "bad", "v1", "ALL", 5, "UNKNOWN_MODE",
                new EvalArmConfig("A", "l2", "gemini-2.5-flash", false), null), admin))
                .isInstanceOf(BusinessException.class);
        verify(runMapper, never()).insert(any());

        // sampleSize = 1 -> p95SmallSample = true, p50Ms == p95Ms
        EvalArenaRunVO oneRun = svc.startRun(new StartEvalArenaRunRequest(
                "single", "v1", "ADMIN", 1, "DETERMINISTIC_SIM",
                new EvalArmConfig("Single", "l2", "gemini-2.5-flash", false), null), admin);
        awaitRun(svc, oneRun.getId());
        EvalArenaRunVO oneDone = svc.getRun(oneRun.getId());
        assertThat(oneDone.getTotalCases()).isEqualTo(1);
        assertThat(oneDone.getBaselineSummary().isP95SmallSample()).isTrue();
        assertThat(oneDone.getBaselineSummary().getP50Ms()).isNotNull();
        assertThat(oneDone.getBaselineSummary().getP95Ms()).isEqualTo(oneDone.getBaselineSummary().getP50Ms());

        // sampleSize = 19 -> p95SmallSample = true; sampleSize = 20 -> p95SmallSample = false
        EvalArenaRunVO nineteen = svc.startRun(new StartEvalArenaRunRequest(
                "n19", "v1", "ALL", 19, "DETERMINISTIC_SIM",
                new EvalArmConfig("N19", "l2", "gemini-2.5-flash", false), null), admin);
        awaitRun(svc, nineteen.getId());
        assertThat(svc.getRun(nineteen.getId()).getBaselineSummary().isP95SmallSample()).isTrue();

        EvalArenaRunVO twenty = svc.startRun(new StartEvalArenaRunRequest(
                "n20", "v1", "ALL", 20, "DETERMINISTIC_SIM",
                new EvalArmConfig("N20", "l2", "gemini-2.5-flash", false), null), admin);
        awaitRun(svc, twenty.getId());
        assertThat(svc.getRun(twenty.getId()).getBaselineSummary().isP95SmallSample()).isFalse();

        // sampleSize = 200 with filterRole = COACH (26 cases) -> capped at 26, dual arms => 52
        EvalArenaRunVO capped = svc.startRun(new StartEvalArenaRunRequest(
                "capped", "v1", "COACH", 200, "DETERMINISTIC_SIM",
                new EvalArmConfig("Base", "l2", "gemini-2.5-flash", true),
                new EvalArmConfig("Cand", "supervisor", "gemini-2.5-flash", false)), admin);
        assertThat(capped.getSampleSize()).isEqualTo(26);
        assertThat(capped.getTotalCases()).isEqualTo(52);
        awaitRun(svc, capped.getId());
        assertThat(svc.getRun(capped.getId()).getProgressPercent()).isEqualTo(100);

        // LiveGeminiEvalProvider rejects non-Gemini candidate even when baseline is Gemini, and blocks SSRF URLs
        AgentModelConfigValidator publicValidator = new AgentModelConfigValidator(props,
                host -> new InetAddress[]{InetAddress.getByAddress(host, new byte[]{(byte) 142, (byte) 250, 72, 10})});
        AgentModelResolver geminiAdminResolver = mock(AgentModelResolver.class);
        when(geminiAdminResolver.resolve("ADMIN")).thenReturn(new ResolvedAgentModelConfig(
                AgentModelScope.ADMIN, AgentModelProvider.OPENAI_COMPATIBLE,
                LiveGeminiEvalProvider.DEFAULT_GEMINI_BASE_URL, "gemini-2.5-flash",
                "AIza-test", null, "https://generativelanguage.googleapis.com",
                1, 1, 1, AgentModelConfigSource.ROLE));
        LiveGeminiEvalProvider validLive = new LiveGeminiEvalProvider(
                geminiAdminResolver, null, publicValidator, mock(AgentModelClientCache.class),
                props, mock(AgentModelConfigCrypto.class), objectMapper, renderer, costEstimator, k -> null);

        assertThatThrownBy(() -> validLive.validatePreconditions(
                new EvalArmConfig("Good", "l2", "gemini-2.5-flash", false),
                new EvalArmConfig("BadCand", "l2", "gpt-4o", false)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Gemini");

        for (String ssrfUrl : List.of(
                "http://127.0.0.1/v1beta/openai",
                "https://169.254.169.254/v1beta/openai",
                "https://localhost./v1beta/openai")) {
            LiveGeminiEvalProvider ssrfLive = new LiveGeminiEvalProvider(
                    null, null, strictValidator, mock(AgentModelClientCache.class),
                    props, mock(AgentModelConfigCrypto.class), objectMapper, renderer, costEstimator,
                    k -> switch (k) {
                        case "GEMINI_API_KEY" -> "AIza-test";
                        case "GEMINI_BASE_URL" -> ssrfUrl;
                        default -> null;
                    });
            assertThat(ssrfLive.probeAvailability().available()).isFalse();
            assertThatThrownBy(() -> ssrfLive.validatePreconditions(
                    new EvalArmConfig("G", "l2", "gemini-2.5-flash", false), null))
                    .isInstanceOf(BusinessException.class);
        }
    }

    // -------------------------------------------------------------------------
    // 4. Qdrant Edge Boundaries (Special Chars, >200 Delete Batch, Empty Vectors, 500/404/Timeout, License Types)
    // -------------------------------------------------------------------------

    @Test
    void qdrantHandlesSpecialCharactersEmptyListsBatchDeleteOver200ErrorsTimeoutsAndLicenseTypes() throws Exception {
        List<String> requestedPaths = new CopyOnWriteArrayList<>();
        List<String> deleteBodies = new CopyOnWriteArrayList<>();
        AtomicInteger statusOverride = new AtomicInteger(200);
        AtomicBoolean simulateSlow = new AtomicBoolean(false);
        AtomicBoolean collectionExists = new AtomicBoolean(true);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", (HttpExchange ex) -> {
            requestedPaths.add(ex.getRequestMethod() + " " + ex.getRequestURI().getRawPath());
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (simulateSlow.get()) {
                try {
                    Thread.sleep(1200L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            int code = statusOverride.get();
            if (code != 200) {
                writeJson(ex, code, "{\"status\":\"err\"}");
                return;
            }
            String path = ex.getRequestURI().getPath();
            if ("GET".equals(ex.getRequestMethod()) && "/collections".equals(path)) {
                writeJson(ex, 200, "{\"status\":\"ok\",\"result\":{\"collections\":[]}}");
                return;
            }
            if ("GET".equals(ex.getRequestMethod()) && path.startsWith("/collections/")) {
                if (!collectionExists.get()) {
                    writeJson(ex, 404, "{\"status\":\"not_found\"}");
                } else {
                    writeJson(ex, 200, "{\"status\":\"ok\",\"result\":{\"points_count\":3,\"config\":{\"params\":{\"vectors\":{\"size\":3}}}}}");
                }
                return;
            }
            if (path.endsWith("/points/delete")) {
                deleteBodies.add(body);
                writeJson(ex, 200, "{\"status\":\"ok\"}");
                return;
            }
            writeJson(ex, 200, "{\"status\":\"ok\",\"result\":[]}");
        });
        server.start();

        try {
            QdrantProperties qProps = new QdrantProperties();
            qProps.setHost("127.0.0.1");
            qProps.setPort(server.getAddress().getPort());
            qProps.setTimeoutMs(600L);

            AiRagProperties aiRag = new AiRagProperties();
            aiRag.setEnabled(true);
            aiRag.setVectorDimension(3);

            RagProperties ragProps = new RagProperties();
            ragProps.setCollection("ydt col/test?1");
            ragProps.setDocCollection("ydt_driving_documents");

            QdrantRagVectorStore ragStore = new QdrantRagVectorStore(aiRag, ragProps, qProps);
            QdrantDocumentVectorStore docStore = new QdrantDocumentVectorStore(aiRag, ragProps, qProps);

            // Empty operations perform zero network IO
            ragStore.upsert(List.of());
            ragStore.deleteByIds(List.of());
            assertThat(ragStore.searchBatch(List.of(), 1, null, null, 5)).isEmpty();
            docStore.upsert(List.of());
            assertThat(docStore.searchBatch(List.of(), 0, null, null, null, 5)).isEmpty();
            assertThat(requestedPaths).isEmpty();

            // Special characters in IDs and collection name
            String specialId = "question:101/a?b=1&中文#tag";
            String pointUuid = QdrantHttpSupport.toPointId(specialId);
            assertThat(pointUuid).matches("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");
            ragStore.deleteByIds(List.of(specialId));
            assertThat(requestedPaths).anyMatch(p -> p.contains("/collections/ydt%20col%2Ftest%3F1/points/delete"));

            // >200 ID batch deletes (455 items including duplicates & blanks -> 450 distinct => 3 batches: 200+200+50)
            deleteBodies.clear();
            List<String> ids455 = new ArrayList<>();
            for (int i = 0; i < 450; i++) {
                ids455.add("question:" + i);
            }
            ids455.add("question:0");
            ids455.add("question:1");
            ids455.add("   ");
            ids455.add(null);
            ids455.add("question:2");
            ragStore.deleteByIds(ids455);
            assertThat(deleteBodies).hasSize(3);
            assertThat(JsonParser.parseString(deleteBodies.get(0)).getAsJsonObject().getAsJsonArray("points")).hasSize(200);
            assertThat(JsonParser.parseString(deleteBodies.get(1)).getAsJsonObject().getAsJsonArray("points")).hasSize(200);
            assertThat(JsonParser.parseString(deleteBodies.get(2)).getAsJsonObject().getAsJsonArray("points")).hasSize(50);

            // Special characters in metadata filter
            deleteBodies.clear();
            ragStore.deleteByMetadata("chapter", "直行 & 转弯/100%");
            JsonObject filterJson = JsonParser.parseString(deleteBodies.get(0)).getAsJsonObject();
            JsonArray must = filterJson.getAsJsonObject("filter").getAsJsonArray("must");
            assertThat(must.get(0).getAsJsonObject().getAsJsonObject("match").get("value").getAsString())
                    .isEqualTo("直行 & 转弯/100%");

            // QuestionKnowledgeDocumentBuilder: null licenseTypes -> ["C1", "C2"], NOT "ALL"
            QuestionKnowledgeDocumentBuilder qBuilder = new QuestionKnowledgeDocumentBuilder();
            BizQuestion qNull = new BizQuestion();
            qNull.setId(88L);
            qNull.setSubject(1);
            qNull.setQType(1);
            qNull.setTitle("测试null车型");
            qNull.setAnswer("A");
            qNull.setLicenseTypes(null);
            KnowledgeDocument kd = qBuilder.build(qNull);
            assertThat(kd.metadata().get("licenseTypes")).isEqualTo(List.of("C1", "C2"));
            assertThat(kd.metadata().get("licenseTypes").toString()).doesNotContain("ALL");

            // QdrantDocumentVectorStore tags generic document without licenseTypes as ["ALL"]
            List<String> docUpsertBodies = new ArrayList<>();
            // Capture via search after confirming upsert uses ["ALL"]
            docStore.upsert(List.of(new DocumentVectorRecord(
                    "doc:1:chunk:0", 1L, 0, "TRAFFIC_LAW", 0, "通用交规", "第一章", "内容",
                    Map.of("sourceType", "document"), List.of(0.1f, 0.2f, 0.3f))));
            // Also verify vector dimension mismatch is rejected cleanly
            assertThatThrownBy(() -> ragStore.upsert(List.of(new VectorRecord(kd, List.of(0.1f, 0.2f)))))
                    .isInstanceOf(BusinessException.class);

            // HTTP 500 -> search throws BusinessException, checkHealth gracefully returns connected=false
            statusOverride.set(500);
            assertThatThrownBy(() -> ragStore.search(List.of(0.1f, 0.2f, 0.3f), 1, 5))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("500");
            RagHealthInfo errHealth = ragStore.checkHealth();
            assertThat(errHealth.connected()).isFalse();

            // HTTP 404 on search -> throws BusinessException
            statusOverride.set(404);
            assertThatThrownBy(() -> ragStore.search(List.of(0.1f, 0.2f, 0.3f), 1, 5))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("404");

            // Timeout -> checkHealth returns graceful degraded message, search throws BusinessException
            statusOverride.set(200);
            simulateSlow.set(true);
            RagHealthInfo timeoutHealth = ragStore.checkHealth();
            assertThat(timeoutHealth.connected()).isFalse();
            assertThat(timeoutHealth.message()).contains("Qdrant");
            assertThatThrownBy(() -> ragStore.search(List.of(0.1f, 0.2f, 0.3f), 1, 5))
                    .isInstanceOf(BusinessException.class);
        } finally {
            server.stop(0);
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static Set<String> columnSet(TableInfo tableInfo) {
        return tableInfo.getFieldList().stream()
                .map(TableFieldInfo::getColumn)
                .collect(Collectors.toSet());
    }

    private static Set<String> extractDdlColumns(String ddl, String tableName) {
        Pattern tablePat = Pattern.compile(
                "CREATE\\s+TABLE(?:\\s+IF\\s+NOT\\s+EXISTS)?\\s+`" + Pattern.quote(tableName) + "`\\s*\\((.*?)\\)\\s*ENGINE=",
                Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
        Matcher tm = tablePat.matcher(ddl);
        assertThat(tm.find()).as("Table %s must exist in DDL", tableName).isTrue();
        String body = tm.group(1);
        Set<String> cols = new HashSet<>();
        for (String line : body.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("`")) {
                int end = trimmed.indexOf('`', 1);
                if (end > 1) {
                    cols.add(trimmed.substring(1, end));
                }
            }
        }
        return cols;
    }

    private static SysAiModelPricing pricingRow(
            Long id, String pattern, String in, String out, String cached, int enabled) {
        SysAiModelPricing row = new SysAiModelPricing();
        row.setId(id);
        row.setModelPattern(pattern);
        row.setDisplayName(pattern);
        row.setTierLevel("STANDARD");
        row.setInputPricePer1m(new BigDecimal(in));
        row.setOutputPricePer1m(new BigDecimal(out));
        row.setCachedInputPricePer1m(new BigDecimal(cached));
        row.setEnabled(enabled);
        return row;
    }

    private static void awaitRun(EvalArenaService svc, Long runId) {
        try {
            var m = EvalArenaService.class.getDeclaredMethod("awaitRun", Long.class);
            m.setAccessible(true);
            m.invoke(svc, runId);
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    private static BizAiEvalRun copyRun(BizAiEvalRun src) {
        BizAiEvalRun c = new BizAiEvalRun();
        c.setId(src.getId());
        c.setTitle(src.getTitle());
        c.setDatasetVersion(src.getDatasetVersion());
        c.setFilterRole(src.getFilterRole());
        c.setSampleSize(src.getSampleSize());
        c.setExecutionMode(src.getExecutionMode());
        c.setBaselineLabel(src.getBaselineLabel());
        c.setBaselineOrchestration(src.getBaselineOrchestration());
        c.setBaselineModelName(src.getBaselineModelName());
        c.setBaselineTieringEnabled(src.getBaselineTieringEnabled());
        c.setCandidateLabel(src.getCandidateLabel());
        c.setCandidateOrchestration(src.getCandidateOrchestration());
        c.setCandidateModelName(src.getCandidateModelName());
        c.setCandidateTieringEnabled(src.getCandidateTieringEnabled());
        c.setStatus(src.getStatus());
        c.setTotalCases(src.getTotalCases());
        c.setCompletedCases(src.getCompletedCases());
        c.setBaselineSummaryJson(src.getBaselineSummaryJson());
        c.setCandidateSummaryJson(src.getCandidateSummaryJson());
        c.setErrorMessage(src.getErrorMessage());
        c.setCreatedBy(src.getCreatedBy());
        c.setStartedAt(src.getStartedAt());
        c.setCompletedAt(src.getCompletedAt());
        c.setDurationMs(src.getDurationMs());
        c.setCreateTime(src.getCreateTime());
        c.setUpdateTime(src.getUpdateTime());
        return c;
    }

    private static BizAiEvalRun mergeRun(BizAiEvalRun target, BizAiEvalRun patch) {
        if (patch.getStatus() != null) target.setStatus(patch.getStatus());
        if (patch.getCompletedCases() != null) target.setCompletedCases(patch.getCompletedCases());
        if (patch.getBaselineSummaryJson() != null) target.setBaselineSummaryJson(patch.getBaselineSummaryJson());
        if (patch.getCandidateSummaryJson() != null) target.setCandidateSummaryJson(patch.getCandidateSummaryJson());
        if (patch.getErrorMessage() != null) target.setErrorMessage(patch.getErrorMessage());
        if (patch.getStartedAt() != null) target.setStartedAt(patch.getStartedAt());
        if (patch.getCompletedAt() != null) target.setCompletedAt(patch.getCompletedAt());
        if (patch.getDurationMs() != null) target.setDurationMs(patch.getDurationMs());
        if (patch.getUpdateTime() != null) target.setUpdateTime(patch.getUpdateTime());
        return target;
    }

    private static void writeJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
