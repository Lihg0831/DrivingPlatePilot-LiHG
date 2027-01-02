package com.jiakao.ydt.finops;

import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentRunPersistenceService;
import com.jiakao.ydt.agent.sse.AgentRunEventHub;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.finops.config.FinopsProperties;
import com.jiakao.ydt.finops.dto.FinopsConfigUpdateRequest;
import com.jiakao.ydt.finops.dto.FinopsOverviewVO;
import com.jiakao.ydt.finops.dto.ModelPricingUpsertRequest;
import com.jiakao.ydt.finops.dto.ModelPricingVO;
import com.jiakao.ydt.finops.entity.BizAiUsageLedger;
import com.jiakao.ydt.finops.entity.SysAiFinopsConfig;
import com.jiakao.ydt.finops.entity.SysAiModelPricing;
import com.jiakao.ydt.finops.mapper.BizAiUsageLedgerMapper;
import com.jiakao.ydt.finops.mapper.SysAiFinopsConfigMapper;
import com.jiakao.ydt.finops.mapper.SysAiModelPricingMapper;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FinopsUsageServiceTest {

    private FinopsProperties properties;
    private SysAiFinopsConfigMapper configMapper;
    private SysAiModelPricingMapper pricingMapper;
    private BizAiUsageLedgerMapper ledgerMapper;
    private FinopsUsageService service;

    @BeforeEach
    void setUp() {
        properties = new FinopsProperties();
        configMapper = mock(SysAiFinopsConfigMapper.class);
        pricingMapper = mock(SysAiModelPricingMapper.class);
        ledgerMapper = mock(BizAiUsageLedgerMapper.class);
        Clock fixedClock = Clock.fixed(Instant.parse("2027-01-01T04:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new FinopsUsageService(properties, configMapper, pricingMapper, ledgerMapper, fixedClock);
    }

    @Test
    void estimatesCostWithExactThenPrefixThenBuiltinFallbackAndCachedDiscount() {
        SysAiModelPricing customPrefix = new SysAiModelPricing();
        customPrefix.setId(1L);
        customPrefix.setModelPattern("gemini-2.5-pro");
        customPrefix.setDisplayName("Gemini Pro Custom");
        customPrefix.setTierLevel("FLAGSHIP");
        customPrefix.setInputPricePer1m(new BigDecimal("10.0000"));
        customPrefix.setOutputPricePer1m(new BigDecimal("40.0000"));
        customPrefix.setCachedInputPricePer1m(new BigDecimal("2.0000"));
        customPrefix.setEnabled(1);
        when(pricingMapper.selectList(any())).thenReturn(List.of(customPrefix));

        // 1,000,000 input (400,000 cached + 600,000 uncached) + 500,000 output
        // = 0.6 * 10 + 0.4 * 2 + 0.5 * 40 = 6 + 0.8 + 20 = 26.800000
        BigDecimal cost = service.estimateCostYuan("gemini-2.5-pro-preview", 1_000_000L, 500_000L, 400_000L);
        assertThat(cost).isEqualByComparingTo("26.800000");

        // Built-in fallback for gemini-2.5-flash-lite (0.70 / 2.80)
        BigDecimal liteCost = service.estimateCostYuan("gemini-2.5-flash-lite", 1_000_000L, 1_000_000L, null);
        assertThat(liteCost).isEqualByComparingTo("3.500000");
    }

    @Test
    void recordsLedgerCallWithShanghaiDateAndNormalizedFields() {
        when(pricingMapper.selectList(any())).thenReturn(List.of());

        service.recordCall(
                "student",
                42L,
                7L,
                "home_chat",
                null,
                "OPENAI_COMPATIBLE",
                "gemini-2.5-flash",
                "STANDARD",
                true,
                2000L,
                1000L,
                500L,
                "provider",
                320L);

        ArgumentCaptor<BizAiUsageLedger> captor = ArgumentCaptor.forClass(BizAiUsageLedger.class);
        verify(ledgerMapper).insert(captor.capture());
        BizAiUsageLedger row = captor.getValue();
        assertThat(row.getLedgerDate()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(row.getRoleCode()).isEqualTo("STUDENT");
        assertThat(row.getFeatureCode()).isEqualTo("HOME_CHAT");
        assertThat(row.getUsageSource()).isEqualTo("PROVIDER");
        assertThat(row.getRoutedByTiering()).isEqualTo(1);
        assertThat(row.getBudgetBlocked()).isEqualTo(0);
        assertThat(row.getEstimatedCostYuan()).isPositive();
    }

    @Test
    void validatesSameFamilyGuardAndSoftWarnRatioOnConfigUpdate() {
        when(configMapper.selectOne(any())).thenReturn(null);

        // Mixing gemini and qwen models while same-family guard is ON must be rejected
        FinopsConfigUpdateRequest badModelReq = new FinopsConfigUpdateRequest();
        badModelReq.setGeminiOnlyGuard(true);
        badModelReq.setLightModelName("qwen-turbo");
        badModelReq.setStandardModelName("gemini-2.5-flash");
        badModelReq.setFlagshipModelName("qwen-max");
        assertThatThrownBy(() -> service.updateConfig(1L, badModelReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("同厂商模型族守卫");

        FinopsConfigUpdateRequest badRatioReq = new FinopsConfigUpdateRequest();
        badRatioReq.setSoftWarnRatio(new BigDecimal("0.05"));
        assertThatThrownBy(() -> service.updateConfig(1L, badRatioReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("软预警比例");

        FinopsConfigUpdateRequest validReq = new FinopsConfigUpdateRequest();
        validReq.setTieringEnabled(false);
        validReq.setLightModelName("qwen-turbo");
        validReq.setStandardModelName("qwen-plus");
        validReq.setFlagshipModelName("qwen-max");
        validReq.setDailyBudgetYuan(new BigDecimal("88.50"));
        var vo = service.updateConfig(1L, validReq);
        assertThat(vo.tieringEnabled()).isFalse();
        assertThat(vo.lightModelName()).isEqualTo("qwen-turbo");
        assertThat(vo.dailyBudgetYuan()).isEqualByComparingTo("88.5000");
        verify(configMapper).insert(any(SysAiFinopsConfig.class));
    }

    @Test
    void upsertsDeletesPricingAndAggregatesOverview() {
        when(pricingMapper.selectOne(any())).thenReturn(null);
        ModelPricingUpsertRequest req = new ModelPricingUpsertRequest();
        req.setModelPattern("gemini-2.5-flash");
        req.setDisplayName("Gemini 2.5 Flash");
        req.setTierLevel("STANDARD");
        req.setInputPricePer1m(new BigDecimal("2.10"));
        req.setOutputPricePer1m(new BigDecimal("17.50"));
        ModelPricingVO created = service.upsertPricing(1L, req);
        assertThat(created.modelPattern()).isEqualTo("gemini-2.5-flash");
        verify(pricingMapper).insert(any(SysAiModelPricing.class));

        SysAiModelPricing existing = new SysAiModelPricing();
        existing.setId(9L);
        when(pricingMapper.selectById(9L)).thenReturn(existing);
        service.deletePricing(1L, 9L);
        verify(pricingMapper).deleteById(9L);

        BizAiUsageLedgerMapper.SummaryAgg summary = new BizAiUsageLedgerMapper.SummaryAgg();
        summary.setTotalCalls(3L);
        summary.setAllowedCalls(2L);
        summary.setBlockedCalls(1L);
        summary.setRoutedCalls(1L);
        summary.setProviderCalls(2L);
        summary.setInputTokens(1500L);
        summary.setOutputTokens(600L);
        summary.setCachedTokens(200L);
        summary.setCostYuan(new BigDecimal("12.340000"));
        when(ledgerMapper.selectWindowSummary(any(), any())).thenReturn(summary);

        BizAiUsageLedgerMapper.DailyAgg dailyAgg = new BizAiUsageLedgerMapper.DailyAgg();
        dailyAgg.setLedgerDate(LocalDate.of(2027, 1, 1));
        dailyAgg.setCalls(2L);
        dailyAgg.setBlockedCalls(1L);
        dailyAgg.setInputTokens(1500L);
        dailyAgg.setOutputTokens(600L);
        dailyAgg.setCostYuan(new BigDecimal("12.340000"));

        BizAiUsageLedgerMapper.GroupAgg roleAgg = new BizAiUsageLedgerMapper.GroupAgg();
        roleAgg.setGroupKey("STUDENT");
        roleAgg.setCalls(2L);
        roleAgg.setBlockedCalls(0L);
        roleAgg.setInputTokens(1500L);
        roleAgg.setOutputTokens(600L);
        roleAgg.setCostYuan(new BigDecimal("12.340000"));

        BizAiUsageLedgerMapper.ModelAgg modelAgg = new BizAiUsageLedgerMapper.ModelAgg();
        modelAgg.setGroupKey("gemini-2.5-flash");
        modelAgg.setTierLevel("STANDARD");
        modelAgg.setCalls(2L);
        modelAgg.setRoutedCalls(1L);
        modelAgg.setInputTokens(1500L);
        modelAgg.setOutputTokens(600L);
        modelAgg.setCostYuan(new BigDecimal("12.340000"));

        when(ledgerMapper.sumCostBetween(any(), any())).thenReturn(new BigDecimal("12.340000"));
        when(ledgerMapper.selectDailySeries(any(), any())).thenReturn(List.of(dailyAgg));
        when(ledgerMapper.selectByRole(any(), any())).thenReturn(List.of(roleAgg));
        when(ledgerMapper.selectByFeature(any(), any())).thenReturn(List.of());
        when(ledgerMapper.selectByModel(any(), any())).thenReturn(List.of(modelAgg));
        when(ledgerMapper.selectList(any())).thenReturn(List.of());

        FinopsOverviewVO overview = service.getOverview(7);
        assertThat(overview.days()).isEqualTo(7);
        assertThat(overview.dailySeries()).hasSize(7);
        assertThat(overview.dailySpentYuan()).isEqualByComparingTo("12.340000");
        assertThat(overview.totalCalls()).isEqualTo(3L);
        assertThat(overview.roleBreakdown()).hasSize(1);
        assertThat(overview.modelBreakdown()).hasSize(1);
        assertThat(overview.pricingList()).isNotEmpty();
    }

    @Test
    void databaseExceptionsFallbackSafelyWithoutCrashingAiCalls() {
        when(ledgerMapper.sumCostBetween(any(), any()))
                .thenThrow(new IllegalStateException("Mock DataSource PreparedStatement is null"));
        when(configMapper.selectOne(any()))
                .thenThrow(new IllegalStateException("Mock DataSource PreparedStatement is null"));
        when(pricingMapper.selectList(any()))
                .thenThrow(new IllegalStateException("Mock DataSource PreparedStatement is null"));

        FinopsUsageService.SpentSnapshot spent = service.currentSpentSnapshot();
        assertThat(spent.dailySpentYuan()).isEqualByComparingTo("0.000000");
        assertThat(spent.monthlySpentYuan()).isEqualByComparingTo("0.000000");
        assertThat(service.getActiveConfigEntity().getLightModelName()).isEqualTo("qwen-turbo");
        assertThat(service.listEffectivePricing()).isNotEmpty();
    }

    @Test
    void persistenceServiceAggregatesRouteAndModelEventsByModelAndUsageSourceWithoutDoubleCounting() {
        AiAgentRunService runService = mock(AiAgentRunService.class);
        AgentRunPersistenceService persistenceService = new AgentRunPersistenceService(runService, (AgentRunEventHub) null);
        FinopsModelTierRouter router = new FinopsModelTierRouter(properties, service);
        FinopsUsageService spyUsage = mock(FinopsUsageService.class);
        persistenceService.setFinopsServices(spyUsage, router);

        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("admin_governance_graph", "ADMIN");
        recorder.useRunId(99L);
        recorder.useGraphModel("gemini-2.5-pro");
        recorder.beginTurn(1);
        recorder.recordModel(
                AgentTrajectoryEvent.ROUTE, "admin_supervisor", "gemini-2.5-flash-lite",
                "sys", "in", "out",
                AgentTrajectoryRecorder.UsageReport.provider(100, 50, 20), 80L, "expert_a", "");
        recorder.recordModel(
                AgentTrajectoryEvent.ROUTE, "admin_supervisor", "gemini-2.5-flash-lite",
                "sys", "in2", "out2",
                AgentTrajectoryRecorder.UsageReport.provider(120, 40, 10), 70L, "FINISH", "");
        recorder.recordModel(
                AgentTrajectoryEvent.MODEL, "admin_author", "gemini-2.5-pro",
                "sys", "in3", "out3",
                AgentTrajectoryRecorder.UsageReport.estimate(500, 300), 220L, null, "delivery");

        SecurityUser admin = new SecurityUser(1L, "admin", "", "ADMIN", null, true);
        AgentOrchestration orch = new AgentOrchestration(
                "admin_governance_graph", "ADMIN", 1, 3, 220L, 90L, 1110L,
                "admin_author", "", false, "");

        persistenceService.persistSuccess(
                admin, 99L, "ADMIN", "admin_governance_graph",
                new Object(), List.of(), false, "ok", orch, recorder, null, System.nanoTime());

        // 2 distinct groups: (gemini-2.5-flash-lite, PROVIDER) and (gemini-2.5-pro, ESTIMATE)
        verify(spyUsage, times(1)).recordCall(
                "ADMIN", 1L, null, FinopsFeatureCode.ROLE_AGENT_ADMIN, 99L,
                "OPENAI_COMPATIBLE", "gemini-2.5-flash-lite", "LIGHT", true,
                220L, 90L, 30L, "PROVIDER", 150L);
        verify(spyUsage, times(1)).recordCall(
                "ADMIN", 1L, null, FinopsFeatureCode.ROLE_AGENT_ADMIN, 99L,
                "OPENAI_COMPATIBLE", "gemini-2.5-pro", "FLAGSHIP", true,
                500L, 300L, null, "ESTIMATE", 220L);
    }
}
