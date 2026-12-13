package com.jiakao.ydt.agent.assembly;

import com.jiakao.ydt.agent.failure.FailureCategory;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentCoverage;
import com.jiakao.ydt.agent.role.model.RoleAgentPublicFacts;
import com.jiakao.ydt.agent.role.model.RoleAgentSituation;
import com.jiakao.ydt.agent.role.scope.ScopeUnavailableException;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-06 FR-06-02 / FR-06-04 / AC-06-02 / AC-06-03:
 * 单一降级策略（{@link DegradationPolicy}）的行为测试。
 */
class DegradationPolicyTest {

    @Test
    void classifiesExceptionsViaFailureClassifierWithoutTurningScopeErrorsIntoNoData() {
        var scopeClassified = DegradationPolicy.classify(new ScopeUnavailableException("越权"));
        assertThat(scopeClassified.category()).isEqualTo(FailureCategory.SCOPE_UNAVAILABLE);
        assertThat(DegradationPolicy.degradedReasonCode(new ScopeUnavailableException("越权")))
                .isEqualTo("SCOPE_UNAVAILABLE")
                .isNotEqualTo("NO_DATA");
    }

    @Test
    void resolvesCanonicalDegradedReasonCode() {
        assertThat(DegradationPolicy.degradedReasonCode(false, true, "maxRounds", true, false)).isNull();
        assertThat(DegradationPolicy.degradedReasonCode(true, true, "", false, true))
                .isEqualTo(DegradationPolicy.DELIVERY_FACT_CONSTRAINT);
        assertThat(DegradationPolicy.degradedReasonCode(true, false, "maxLlmCalls", false, false))
                .isEqualTo("MAX_LLM_CALLS");
        assertThat(DegradationPolicy.degradedReasonCode(true, false, "", true, true))
                .isEqualTo("PARTIAL_FACTS");
        assertThat(DegradationPolicy.degradedReasonCode(true, false, "", false, false))
                .isEqualTo("NO_DELIVERY");
    }

    @Test
    void markPartialTransitionsAnalyzedOrNoDataToPartialAndPreservesOtherFields() {
        RoleAgentAnalysisResponse base = new RoleAgentAnalysisResponse(
                10L, "COACH_TEACHING", "TEACHING_PLAN", "NO_DATA", false,
                "名下学员", LocalDateTime.now(), "暂无数据", List.of(), List.of(),
                null, List.of(), List.of(), List.of(),
                new RoleAgentSituation("NO_DATA", "无数据", "无", List.of(), List.of()),
                RoleAgentPublicFacts.empty(), RoleAgentCoverage.empty(), List.of());

        RoleAgentAnalysisResponse partial = DegradationPolicy.markPartial(base);
        assertThat(partial.degraded()).isTrue();
        assertThat(partial.resultState()).isEqualTo("PARTIAL");
        assertThat(partial.runId()).isEqualTo(10L);
    }

    @Test
    void buildsFactConstraintAndFormatterFallbacksAndRecordsDegradedResult() {
        RoleAgentNarrativeTemplates templates = new RoleAgentNarrativeTemplates();
        var fallback = DegradationPolicy.buildFactConstraintFallback(
                templates, "第1行的数字 99 不在服务端事实中", "原始正文");
        assertThat(fallback.reasonCode()).isEqualTo(DegradationPolicy.DELIVERY_FACT_CONSTRAINT);
        assertThat(fallback.notice()).startsWith(AgentGraphResult.DEGRADE_LABEL)
                .contains("交付物事实约束");
        assertThat(fallback.delivery()).contains("原始正文");

        AgentOrchestration orch = new AgentOrchestration(
                "coach_teaching_graph", "COACH", 1, 1, 10, 10, 20, "teaching_plan_author", "", false, "");
        AgentGraphResult baseRun = new AgentGraphResult(
                "coach_teaching_graph", AgentGraphResult.STATUS_COMPLETED, "原始正文", orch, List.of());
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("coach_teaching_graph", "COACH");

        AgentGraphResult degraded = DegradationPolicy.buildDegradedResult(
                baseRun, recorder, fallback.delivery(),
                DegradationPolicy.DELIVERY_FACT_CONSTRAINT, "第1行的数字 99 不在服务端事实中");
        assertThat(degraded.status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(degraded.orchestration().degraded()).isTrue();
        assertThat(degraded.orchestration().guardrailTripped())
                .isEqualTo(DegradationPolicy.DELIVERY_FACT_CONSTRAINT);
        assertThat(recorder.events())
                .extracting(AgentTrajectoryEvent::event)
                .contains(AgentTrajectoryEvent.FINALIZE);
    }
}
