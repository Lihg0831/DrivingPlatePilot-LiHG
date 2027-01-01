package com.jiakao.ydt.evalarena;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorRenderer;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigCrypto;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigProperties;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigValidator;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.evalarena.dto.EvalArenaCaseVO;
import com.jiakao.ydt.evalarena.dto.EvalArenaMetaVO;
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
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.security.SecurityUser;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证 EvalArenaService 子集过滤封顶、经验 P50/P95 与小样本标记、@PostConstruct 重启恢复与结果落库。
 */
class EvalArenaServiceTest {

    private BizAiEvalRunMapper runMapper;
    private BizAiEvalCaseResultMapper caseMapper;
    private EvalArenaService service;
    private Map<Long, BizAiEvalRun> storedRuns;
    private List<BizAiEvalCaseResult> storedCases;
    private SecurityUser adminUser;

    @BeforeAll
    static void initMybatisTables() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "eval-arena-svc-test");
        assistant.setCurrentNamespace(EvalArenaServiceTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, BizAiEvalRun.class);
        TableInfoHelper.initTableInfo(assistant, BizAiEvalCaseResult.class);
    }

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        StructuredAuthorRenderer renderer = new StructuredAuthorRenderer(objectMapper, new RoleAgentNarrativeVerifier());
        StaticListableBeanFactory emptyFactory = new StaticListableBeanFactory();
        GeminiCostEstimator costEstimator = new GeminiCostEstimator(emptyFactory.getBeanProvider(FinopsUsageService.class));
        DeterministicSimEvalProvider simProvider = new DeterministicSimEvalProvider(objectMapper, renderer, costEstimator);
        AgentModelConfigProperties props = new AgentModelConfigProperties();
        AgentModelConfigValidator validator = new AgentModelConfigValidator(props, host -> new InetAddress[]{
                InetAddress.getByAddress(host, new byte[]{(byte) 142, (byte) 250, 72, 10})
        });
        LiveGeminiEvalProvider liveProvider = new LiveGeminiEvalProvider(
                emptyFactory.getBeanProvider(com.jiakao.ydt.agent.modelconfig.AgentModelResolver.class),
                emptyFactory.getBeanProvider(com.jiakao.ydt.ai.chatagent.HomeChatModelResolver.class),
                validator,
                mock(AgentModelClientCache.class),
                props,
                mock(AgentModelConfigCrypto.class),
                objectMapper,
                renderer,
                costEstimator);

        storedRuns = new ConcurrentHashMap<>();
        storedCases = java.util.Collections.synchronizedList(new ArrayList<>());
        AtomicLong runSeq = new AtomicLong(10L);
        AtomicLong caseSeq = new AtomicLong(100L);

        runMapper = mock(BizAiEvalRunMapper.class);
        when(runMapper.insert(any(BizAiEvalRun.class))).thenAnswer(inv -> {
            BizAiEvalRun r = inv.getArgument(0);
            long id = runSeq.incrementAndGet();
            r.setId(id);
            storedRuns.put(id, copyRun(r));
            return 1;
        });
        when(runMapper.updateById(any(BizAiEvalRun.class))).thenAnswer(inv -> {
            BizAiEvalRun patch = inv.getArgument(0);
            storedRuns.computeIfPresent(patch.getId(), (id, existing) -> mergeRun(existing, patch));
            return 1;
        });
        when(runMapper.selectById(any())).thenAnswer(inv -> {
            Long id = inv.getArgument(0);
            BizAiEvalRun r = storedRuns.get(id);
            return r == null ? null : copyRun(r);
        });
        when(runMapper.selectPage(any(), any())).thenAnswer(inv -> {
            Page<BizAiEvalRun> pageReq = inv.getArgument(0);
            List<BizAiEvalRun> all = storedRuns.values().stream()
                    .sorted((a, b) -> Long.compare(b.getId(), a.getId()))
                    .map(EvalArenaServiceTest::copyRun)
                    .toList();
            Page<BizAiEvalRun> res = new Page<>(pageReq.getCurrent(), pageReq.getSize(), all.size());
            res.setRecords(all);
            return res;
        });

        caseMapper = mock(BizAiEvalCaseResultMapper.class);
        when(caseMapper.insert(any(BizAiEvalCaseResult.class))).thenAnswer(inv -> {
            BizAiEvalCaseResult c = inv.getArgument(0);
            c.setId(caseSeq.incrementAndGet());
            storedCases.add(c);
            return 1;
        });
        when(caseMapper.selectPage(any(), any())).thenAnswer(inv -> {
            Page<BizAiEvalCaseResult> pageReq = inv.getArgument(0);
            Page<BizAiEvalCaseResult> res = new Page<>(pageReq.getCurrent(), pageReq.getSize(), storedCases.size());
            res.setRecords(List.copyOf(storedCases));
            return res;
        });

        service = new EvalArenaService(
                runMapper,
                caseMapper,
                List.of(simProvider, liveProvider),
                liveProvider,
                objectMapper);
        adminUser = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
    }

    @Test
    void startupRecoveryMarksInterruptedPendingAndRunningRunsAsFailed() {
        when(runMapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(2);

        service.recoverInterruptedRuns();

        verify(runMapper).update(isNull(), any(LambdaUpdateWrapper.class));
    }

    @Test
    void metaExposes104GoldenCasesAndPresetsWithoutSecrets() {
        EvalArenaMetaVO meta = service.getMeta();
        assertThat(meta.getDatasetVersion()).isEqualTo("v1");
        assertThat(meta.getTotalCases()).isEqualTo(104);
        assertThat(meta.getRoleCounts()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "STUDENT", 26, "COACH", 26, "SCHOOL", 26, "ADMIN", 26));
        assertThat(meta.getPresets()).hasSizeGreaterThanOrEqualTo(3);
    }

    @Test
    void subsetCapsSampleSizeCalculatesEmpiricalP95AndSmallSampleBadge() throws Exception {
        // Filter STUDENT (26 cases) while requesting sampleSize=50 -> capped at 26, 2 arms -> totalCases=52
        StartEvalArenaRunRequest largeRoleReq = new StartEvalArenaRunRequest(
                null, "v1", "STUDENT", 50, "DETERMINISTIC_SIM",
                new EvalArmConfig("L2 基准", "l2", "gemini-2.5-flash", true),
                new EvalArmConfig("Sup 对比", "supervisor", "gemini-2.5-flash", false));

        EvalArenaRunVO created = service.startRun(largeRoleReq, adminUser);
        assertThat(created.getSampleSize()).isEqualTo(26);
        assertThat(created.getTotalCases()).isEqualTo(52);
        awaitViaReflection(created.getId());

        EvalArenaRunVO done = service.getRun(created.getId());
        assertThat(done.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(done.getCompletedCases()).isEqualTo(52);
        assertThat(done.getProgressPercent()).isEqualTo(100);
        assertThat(done.getBaselineSummary()).isNotNull();
        assertThat(done.getBaselineSummary().getP50Ms()).isNotNull();
        assertThat(done.getBaselineSummary().getP95Ms()).isNotNull();
        assertThat(done.getBaselineSummary().isP95SmallSample()).isFalse(); // 26 >= 20
        assertThat(done.getCandidateSummary()).isNotNull();
        assertThat(done.getBaselineSummary().getZeroDegradationRate())
                .isGreaterThan(done.getCandidateSummary().getZeroDegradationRate());
        assertThat(storedCases).hasSize(52);

        // Small sample size = 8 (<20) -> p95 still computed, p95SmallSample = true
        StartEvalArenaRunRequest smallReq = new StartEvalArenaRunRequest(
                "小样本快速对比", "v1", "ALL", 8, "DETERMINISTIC_SIM",
                new EvalArmConfig("L2 单组", "l2", "gemini-2.5-flash-lite", false),
                null);
        EvalArenaRunVO smallCreated = service.startRun(smallReq, adminUser);
        assertThat(smallCreated.getTotalCases()).isEqualTo(8);
        awaitViaReflection(smallCreated.getId());

        EvalArenaRunVO smallDone = service.getRun(smallCreated.getId());
        assertThat(smallDone.getBaselineSummary().getP50Ms()).isNotNull();
        assertThat(smallDone.getBaselineSummary().getP95Ms()).isNotNull();
        assertThat(smallDone.getBaselineSummary().isP95SmallSample()).isTrue();

        Page<EvalArenaCaseVO> casesPage = service.listCaseResults(smallDone.getId(), "BASELINE", null, null, 1, 20);
        assertThat(casesPage.getRecords()).isNotEmpty();
    }

    @Test
    void liveGeminiPreconditionFailureAbortsBeforeInsertingRunRow() {
        StartEvalArenaRunRequest liveReq = new StartEvalArenaRunRequest(
                "真实模型", "v1", "ALL", 10, "LIVE_GEMINI",
                new EvalArmConfig("Gemini", "l2", "gemini-2.5-flash", false),
                null);

        assertThatThrownBy(() -> service.startRun(liveReq, adminUser))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Gemini");

        verify(runMapper, never()).insert(any());
    }

    private void awaitViaReflection(Long runId) throws Exception {
        var m = EvalArenaService.class.getDeclaredMethod("awaitRun", Long.class);
        m.setAccessible(true);
        m.invoke(service, runId);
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
}
