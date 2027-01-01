package com.jiakao.ydt.evalarena;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.golden.GoldenCase;
import com.jiakao.ydt.agent.golden.GoldenDatasetLoader;
import com.jiakao.ydt.agent.golden.GoldenEvaluationReport;
import com.jiakao.ydt.agent.golden.GoldenEvaluator;
import com.jiakao.ydt.agent.golden.GoldenRunOutcome;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorRenderer;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.evalarena.dto.EvalArmConfig;
import com.jiakao.ydt.evalarena.spi.DeterministicSimEvalProvider;
import com.jiakao.ydt.evalarena.spi.EvalCaseExecutionResult;
import com.jiakao.ydt.evalarena.spi.EvalExecutionContext;
import com.jiakao.ydt.evalarena.spi.GeminiCostEstimator;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证内置确定性模拟引擎（DETERMINISTIC_SIM）可在零外部 API Key 下跑通全量 104 条黄金集 v1，
 * 并真实区分 L2 与 Supervisor / 分级路由在零降级率、延迟与成本上的差异。
 */
class DeterministicSimEvalProviderTest {

    private GoldenDatasetLoader.LoadedDataset v1;
    private GoldenEvaluator evaluator;
    private DeterministicSimEvalProvider provider;

    @BeforeEach
    void setUp() {
        v1 = new GoldenDatasetLoader().load("v1");
        evaluator = new GoldenEvaluator();
        ObjectMapper mapper = new ObjectMapper();
        StructuredAuthorRenderer renderer = new StructuredAuthorRenderer(mapper, new RoleAgentNarrativeVerifier());
        StaticListableBeanFactory emptyFactory = new StaticListableBeanFactory();
        GeminiCostEstimator costEstimator = new GeminiCostEstimator(emptyFactory.getBeanProvider(FinopsUsageService.class));
        provider = new DeterministicSimEvalProvider(mapper, renderer, costEstimator);
    }

    @Test
    void runsFull104GoldenCasesOfflineInBothL2AndSupervisorModesWithZeroFailures() {
        EvalArmConfig l2Arm = new EvalArmConfig("L2 基准", "l2", "gemini-2.5-flash", true);
        EvalArmConfig supArm = new EvalArmConfig("Supervisor 对比", "supervisor", "gemini-2.5-flash", false);

        List<EvalCaseExecutionResult> l2Results = executeAll(l2Arm);
        List<EvalCaseExecutionResult> supResults = executeAll(supArm);

        GoldenEvaluationReport l2Report = evaluator.evaluate(
                "v1", "DETERMINISTIC_SIM", 1,
                DeterministicSimEvalProvider.REAL_MODEL_STATUS, "",
                v1.cases(), v1.expectationsById(),
                l2Results.stream().map(EvalCaseExecutionResult::outcome).toList(),
                java.util.Map.of());

        GoldenEvaluationReport supReport = evaluator.evaluate(
                "v1", "DETERMINISTIC_SIM", 1,
                DeterministicSimEvalProvider.REAL_MODEL_STATUS, "",
                v1.cases(), v1.expectationsById(),
                supResults.stream().map(EvalCaseExecutionResult::outcome).toList(),
                java.util.Map.of());

        assertThat(l2Report.totalCases()).isEqualTo(104);
        assertThat(l2Report.failedCases()).as("L2 失败用例: %s",
                l2Report.caseResults().stream().filter(c -> !c.passed()).toList()).isZero();
        assertThat(l2Report.unauthorizedPassCount()).isZero();
        assertThat(l2Report.factConsistencyRate()).isEqualTo(1.0);
        assertThat(l2Report.sectionCompletenessRate()).isEqualTo(1.0);
        assertThat(l2Report.emptyStateAccuracy()).isEqualTo(1.0);

        assertThat(supReport.totalCases()).isEqualTo(104);
        assertThat(supReport.failedCases()).as("Supervisor 失败用例: %s",
                supReport.caseResults().stream().filter(c -> !c.passed()).toList()).isZero();
        assertThat(supReport.unauthorizedPassCount()).isZero();
        assertThat(supReport.factConsistencyRate()).isEqualTo(1.0);

        // L2 avoids router guardrail & compatibility formatter degradations present in supervisor
        assertThat(l2Report.degradationRate()).isLessThan(supReport.degradationRate());

        double l2AvgDuration = l2Results.stream()
                .map(EvalCaseExecutionResult::outcome)
                .mapToLong(GoldenRunOutcome::durationMs)
                .average()
                .orElse(0.0);
        double supAvgDuration = supResults.stream()
                .map(EvalCaseExecutionResult::outcome)
                .mapToLong(GoldenRunOutcome::durationMs)
                .average()
                .orElse(0.0);
        assertThat(l2AvgDuration).isLessThan(supAvgDuration);

        assertThat(l2Results).allSatisfy(res -> {
            assertThat(res.usageSource()).isEqualTo("ESTIMATE");
            assertThat(res.realModelStatus()).isEqualTo(DeterministicSimEvalProvider.REAL_MODEL_STATUS);
            assertThat(res.estimatedCostYuan()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        });
    }

    private List<EvalCaseExecutionResult> executeAll(EvalArmConfig arm) {
        EvalExecutionContext ctx = new EvalExecutionContext(1L, "BASELINE", arm, 1L);
        List<EvalCaseExecutionResult> results = new ArrayList<>(v1.cases().size());
        for (GoldenCase gc : v1.cases()) {
            results.add(provider.executeCase(gc, v1.expectationsById().get(gc.id()), arm, ctx));
        }
        return results;
    }
}
