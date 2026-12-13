package com.jiakao.ydt.agent.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.failure.ClassifiedFailure;
import com.jiakao.ydt.agent.failure.FailureCategory;
import com.jiakao.ydt.agent.failure.FailureClassifier;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.model.DrivingAgentStep;
import com.jiakao.ydt.agent.observability.AgentObservabilityService;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentCoverage;
import com.jiakao.ydt.agent.role.model.RoleAgentPriority;
import com.jiakao.ydt.agent.role.model.RoleAgentPublicFacts;
import com.jiakao.ydt.agent.role.model.RoleAgentRecommendation;
import com.jiakao.ydt.agent.role.model.RoleAgentSituation;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.ai.history.AiHistoryJsonCodec;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.dto.aihistory.AiAgentRunDetail;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import com.jiakao.ydt.dto.observability.AdminAgentRunObservabilityView;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * SPEC-06 T6-1 (FR-06-01, AC-06-01) TDD tests for {@link AgentAnalysisOutcome},
 * {@link AdminDiagnosticView}, {@link StudentResponseAdapter}, and {@link RoleResponseAdapter}.
 */
class AgentAnalysisOutcomeAndAdaptersTest {

    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    @Test
    void outcomeForcesAdminDiagnosticsNullForAllNonAdminRoles() {
        AdminDiagnosticView diagnosticView = sampleDiagnosticView(101L);
        BusinessDashboardView dashboard = sampleDashboard("GOOD", "状态良好");

        for (String nonAdminRole : List.of("STUDENT", "COACH", "SCHOOL", "USER", "", "student")) {
            AgentAnalysisOutcome outcome = new AgentAnalysisOutcome(
                    101L,
                    nonAdminRole,
                    "STUDENT_DRIVING",
                    "student_driving_graph",
                    OutcomeState.SUCCEEDED,
                    dashboard,
                    AgentAnalysisOutcome.Delivery.of("摘要", "## 正文"),
                    AgentAnalysisOutcome.FactView.empty(),
                    List.of(),
                    diagnosticView,
                    null);
            assertThat(outcome.adminDiagnostics())
                    .as("非 ADMIN 角色 %s 的 adminDiagnostics 必须恒为 null", nonAdminRole)
                    .isNull();
        }

        AgentAnalysisOutcome nullRoleOutcome = new AgentAnalysisOutcome(
                102L,
                null,
                "STUDENT_DRIVING",
                "student_driving_graph",
                OutcomeState.SUCCEEDED,
                dashboard,
                AgentAnalysisOutcome.Delivery.of("摘要", "## 正文"),
                AgentAnalysisOutcome.FactView.empty(),
                List.of(),
                diagnosticView,
                null);
        assertThat(nullRoleOutcome.adminDiagnostics()).isNull();

        for (String adminRole : List.of("ADMIN", "admin", " ADMIN ")) {
            AgentAnalysisOutcome adminOutcome = new AgentAnalysisOutcome(
                    103L,
                    adminRole,
                    "ADMIN_GOVERNANCE",
                    "admin_governance_graph",
                    OutcomeState.SUCCEEDED,
                    dashboard,
                    AgentAnalysisOutcome.Delivery.of("平台摘要", "## 治理结论"),
                    AgentAnalysisOutcome.FactView.empty(),
                    List.of(),
                    diagnosticView,
                    null);
            assertThat(adminOutcome.roleCode()).isEqualTo("ADMIN");
            assertThat(adminOutcome.adminDiagnostics()).isSameAs(diagnosticView);
        }
    }

    @Test
    void failureViewRedactsSecretsAndConstructsFromClassifiedFailure() {
        ClassifiedFailure classified = FailureClassifier.classify(new SecurityException("denied sk-secret1234567890"));
        FailureView view = FailureView.from(classified);
        assertThat(view.category()).isEqualTo(FailureCategory.TOOL_REJECTED);
        assertThat(view.retryable()).isFalse();
        assertThat(view.message()).doesNotContain("sk-secret");

        FailureView direct = new FailureView(
                FailureCategory.PROVIDER_AUTH,
                "AUTH_FAILED",
                "鉴权失败 13800138000 sk-abc1234567890",
                false);
        assertThat(direct.message()).doesNotContain("13800138000").doesNotContain("sk-abc");
    }

    @Test
    void observabilityServiceBuildsAdminDiagnosticViewAndPreservesLegacyDetailConstructors() throws Exception {
        BizAiAgentRunMapper mapper = mock(BizAiAgentRunMapper.class);
        AgentObservabilityService obsService = new AgentObservabilityService(mapper, new AiHistoryJsonCodec(JSON));

        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("coach_teaching_graph", "COACH");
        recorder.useRunId(55L);
        var s1 = recorder.beginSpan(AgentTrajectoryEvent.SPAN_TOOL, "COACH_FACTS", "", "取证 13800138000");
        recorder.endSpan(s1, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "完成");
        var s2 = recorder.beginSpan(AgentTrajectoryEvent.SPAN_FINAL_AUTHOR, "teaching_plan_author", "", "作者");
        recorder.endSpan(s2, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "完成");

        BizAiAgentRun row = new BizAiAgentRun();
        row.setId(55L);
        row.setRoleCode("COACH");
        row.setAgentType("COACH_TEACHING");
        row.setGraphId("coach_teaching_graph");
        row.setStatus("DEGRADED");
        row.setDegraded(true);
        row.setDegradedReasonCode("MAX_LLM_CALLS");
        row.setModelName("qwen-plus");
        row.setModelConfigSource("GLOBAL");
        row.setModelScopeCode("ALL");
        row.setModelGlobalRevision(3);
        row.setModelBaseUrl("https://internal.secret.local/v1");
        row.setErrorType("GuardrailTrip");
        row.setErrorMessage("sk-secret-key-9999999999 SELECT * FROM sys_user");
        row.setLlmCalls(4);
        row.setToolCalls(1);
        row.setInputTokens(300L);
        row.setOutputTokens(120L);
        row.setUsageSource("PROVIDER");
        row.setDurationMs(850L);
        row.setTrajectoryJson(new AiHistoryJsonCodec(JSON).writeTrajectory(recorder.persistedEvents()));
        when(mapper.selectById(55L)).thenReturn(row);

        AdminAgentRunObservabilityView obsView = obsService.getRunObservability(55L);
        AdminDiagnosticView fromRow = obsService.buildAdminDiagnosticView(row);
        AdminDiagnosticView fromObs = obsService.toAdminDiagnosticView(obsView);

        assertThat(fromRow).isEqualTo(fromObs);
        assertThat(fromRow.runId()).isEqualTo(55L);
        assertThat(fromRow.degradedReasonCode()).isEqualTo("MAX_LLM_CALLS");
        assertThat(fromRow.degradedReasonLabel()).isEqualTo("模型调用上限");
        assertThat(fromRow.model().modelName()).isEqualTo("qwen-plus");
        assertThat(fromRow.metrics().llmCalls()).isEqualTo(4);
        assertThat(fromRow.spans()).hasSize(4);
        assertThat(fromRow.nodeFlow()).containsExactly("COACH_FACTS", "teaching_plan_author");
        assertThat(fromRow.errorMessage()).doesNotContain("sk-secret-key").doesNotContain("SELECT * FROM sys_user");

        // Legacy 14/15/18/20-component constructors on AiAgentRunDetail remain intact with null adminDiagnostics
        AiAgentRunDetail legacy20 = new AiAgentRunDetail(
                55L, "COACH_TEACHING", "t", "DEGRADED", true,
                JSON.readTree("{}"), JSON.readTree("{}"), List.of(), "sum",
                null, null, null, null, 100L, "md", "coach_teaching_graph",
                null, List.of(), "qwen-plus", null);
        assertThat(legacy20.adminDiagnostics()).isNull();

        AiAgentRunDetail admin21 = new AiAgentRunDetail(
                55L, "COACH_TEACHING", "t", "DEGRADED", true,
                JSON.readTree("{}"), JSON.readTree("{}"), List.of(), "sum",
                null, null, null, null, 100L, "md", "coach_teaching_graph",
                null, List.of(), "qwen-plus", null, fromRow);
        assertThat(admin21.adminDiagnostics()).isSameAs(fromRow);
    }

    @Test
    void studentResponseAdapterMapsOutcomeWithoutRecomputingFactsAndPreservesExternalJsonShape() throws Exception {
        MockExamStatsTool.Stats stats = new MockExamStatsTool.Stats(
                1, 3, 88.5, 92, 66.7, List.of(85, 88, 92), "上升", List.of(), List.of("交通标志"), List.of("单选题"));
        WrongBookTool.Result wrongBook = new WrongBookTool.Result(
                1, 5, 8, List.of(), Map.of("交通标志", 3), Map.of("单选题", 5));
        List<AiSource> sources = List.of(new AiSource("q-1", 11L, 1, "交通标志", 0.91f));
        DrivingAgentStep step = new DrivingAgentStep("MOCK_EXAM_STATS", Map.of());
        step.markSucceeded("ok");
        AgentOrchestration orchestration = new AgentOrchestration(
                "student_driving_graph", "STUDENT", 1, 1, 120L, 60L, 180L,
                "study_plan_author", "", false, "");
        BusinessDashboardView dashboard = sampleDashboard("ATTENTION", "继续巩固交通标志错题");

        AgentAnalysisOutcome outcome = new AgentAnalysisOutcome(
                88L,
                "STUDENT",
                "STUDENT_DRIVING",
                "student_driving_graph",
                OutcomeState.SUCCEEDED,
                dashboard,
                AgentAnalysisOutcome.Delivery.of("平均分88.5分，建议复练交通标志错题。", "## 每日题量\n\n模拟3次。"),
                new AgentAnalysisOutcome.FactView(
                        "", RoleAgentPublicFacts.empty(), RoleAgentCoverage.empty(), sources, List.of()),
                List.of("仅覆盖模拟考与错题本"),
                sampleDiagnosticView(88L), // must be stripped to null by AgentAnalysisOutcome!
                null);

        assertThat(outcome.adminDiagnostics()).isNull();

        DrivingAgentResponse adapted = StudentResponseAdapter.toDrivingAgentResponse(
                outcome,
                new StudentResponseAdapter.Context(
                        1, stats, wrongBook, List.of(step), 1, "READY", orchestration, false));

        assertThat(adapted.getRunId()).isEqualTo(88L);
        assertThat(adapted.getSubject()).isEqualTo(1);
        assertThat(adapted.getAdvice()).isEqualTo("平均分88.5分，建议复练交通标志错题。");
        assertThat(adapted.getDelivery()).isEqualTo("## 每日题量\n\n模拟3次。");
        assertThat(adapted.isDegraded()).isFalse();
        assertThat(adapted.isBaseline()).isFalse();
        assertThat(adapted.getExamCount()).isEqualTo(3);
        assertThat(adapted.getAverageScore()).isEqualTo(88.5);
        assertThat(adapted.getLatestScore()).isEqualTo(92);
        assertThat(adapted.getPassRate()).isEqualTo(66.7);
        assertThat(adapted.getWrongQuestionCount()).isEqualTo(5);
        assertThat(adapted.getTotalWrongTimes()).isEqualTo(8);
        assertThat(adapted.getWeakChapters()).containsExactly("交通标志");
        assertThat(adapted.getSources()).containsExactlyElementsOf(sources);
        assertThat(adapted.getSteps()).hasSize(1);
        assertThat(adapted.getReplanningRounds()).isEqualTo(1);
        assertThat(adapted.getKnowledgeStatus()).isEqualTo("READY");
        assertThat(adapted.getOrchestration()).isSameAs(orchestration);
        assertThat(adapted.getDashboard()).isSameAs(dashboard);

        JsonNode json = JSON.readTree(JSON.writeValueAsString(adapted));
        assertThat(json.has("adminDiagnostics")).isFalse();
        assertThat(json.get("adviceTruncated").asBoolean()).isFalse();
        assertThat(json.get("runId").asLong()).isEqualTo(88L);
    }

    @Test
    void roleResponseAdapterMapsOutcomeWithoutRecomputingFactsAndNeverLeaksAdminDiagnostics() throws Exception {
        LocalDateTime now = LocalDateTime.of(2026, 12, 13, 10, 0, 0);
        RoleAgentPublicFacts publicFacts = new RoleAgentPublicFacts(
                List.of(),
                List.of(),
                List.of(new RoleAgentPublicFacts.Aggregate("enrollment_total", "ALL", 80L, now)),
                List.of(),
                List.of());
        RoleAgentCoverage coverage = new RoleAgentCoverage(0, 0, 1, 0, 0, 0, 0, now);
        List<RoleAgentPriority> priorities = List.of(
                new RoleAgentPriority("报名总数", "LOW", List.of("共80条"), now, "常规巡检"));
        List<RoleAgentRecommendation> recs = List.of(new RoleAgentRecommendation("LOW", "按周期复核平台聚合指标"));
        RoleAgentSituation situation = new RoleAgentSituation("HEALTHY", "平台平稳", "聚合指标正常", List.of(), List.of());
        AgentOrchestration orchestration = new AgentOrchestration(
                "admin_governance_graph", "ADMIN", 1, 1, 100L, 80L, 180L,
                "admin_governance_author", "maxRounds", true, "轮次上限");
        BusinessDashboardView dashboard = sampleDashboard("WARNING", "存在平台降级说明");

        AgentAnalysisOutcome outcome = new AgentAnalysisOutcome(
                99L,
                "ADMIN",
                "ADMIN_GOVERNANCE",
                "admin_governance_graph",
                OutcomeState.DEGRADED,
                dashboard,
                AgentAnalysisOutcome.Delivery.of("平台共80条报名记录，已降级。", "[降级] 轮次上限"),
                new AgentAnalysisOutcome.FactView(
                        "PLATFORM_HEALTH",
                        publicFacts,
                        coverage,
                        List.of(),
                        List.of("管理员结果仅保留平台聚合事实，不含个人明细。")),
                List.of("管理员结果仅保留平台聚合事实，不含个人明细。"),
                sampleDiagnosticView(99L),
                FailureView.from(FailureClassifier.classifyReasonCode("MAX_ROUNDS")));

        // Outcome keeps adminDiagnostics for ADMIN internally
        assertThat(outcome.adminDiagnostics()).isNotNull();

        RoleAgentAnalysisResponse adapted = RoleResponseAdapter.toRoleAgentAnalysisResponse(
                outcome,
                new RoleResponseAdapter.Context(
                        "PLATFORM_HEALTH",
                        "ANALYZED",
                        "平台级聚合范围",
                        now,
                        priorities,
                        recs,
                        null,
                        List.of(new AiAgentToolTrace("ADMIN_ENROLLMENT_SUMMARY", "SUCCEEDED", null)),
                        situation,
                        orchestration,
                        false));

        assertThat(adapted.runId()).isEqualTo(99L);
        assertThat(adapted.agentType()).isEqualTo("ADMIN_GOVERNANCE");
        assertThat(adapted.analysisType()).isEqualTo("PLATFORM_HEALTH");
        assertThat(adapted.resultState()).isEqualTo("PARTIAL");
        assertThat(adapted.degraded()).isTrue();
        assertThat(adapted.scopeLabel()).isEqualTo("平台级聚合范围");
        assertThat(adapted.summary()).isEqualTo("平台共80条报名记录，已降级。");
        assertThat(adapted.facts()).isSameAs(publicFacts);
        assertThat(adapted.coverage()).isSameAs(coverage);
        assertThat(adapted.priorities()).isEqualTo(priorities);
        assertThat(adapted.delivery()).isEqualTo("[降级] 轮次上限");
        assertThat(adapted.orchestration()).isSameAs(orchestration);
        assertThat(adapted.dashboard()).isSameAs(dashboard);

        // Public RoleAgentAnalysisResponse JSON must keep exact 21-field shape without adminDiagnostics
        JsonNode json = JSON.readTree(JSON.writeValueAsString(adapted));
        assertThat(json.has("adminDiagnostics")).isFalse();
        assertThat(json.get("resultState").asText()).isEqualTo("PARTIAL");
        assertThat(json.get("degraded").asBoolean()).isTrue();
    }

    @Test
    void adaptersHandleNoDataAndFailedStatesConsistently() {
        BusinessDashboardView noDataDashboard = sampleDashboard("NO_DATA", "当前暂无可分析数据");
        AgentAnalysisOutcome studentNoData = new AgentAnalysisOutcome(
                201L, "STUDENT", "STUDENT_DRIVING", "student_driving_graph",
                OutcomeState.NO_DATA, noDataDashboard,
                AgentAnalysisOutcome.Delivery.of("", "## 每日题量\n\n暂无练习记录。"),
                AgentAnalysisOutcome.FactView.empty(), List.of(), null, null);
        DrivingAgentResponse studentNoDataResp = StudentResponseAdapter.toDrivingAgentResponse(
                studentNoData,
                new StudentResponseAdapter.Context(1, null, null, List.of(), 0, "SKIPPED_NOT_NEEDED", null, false));
        assertThat(studentNoDataResp.isDegraded()).isFalse();
        assertThat(studentNoDataResp.isBaseline()).isTrue();
        assertThat(studentNoDataResp.getAdvice()).isEqualTo("当前暂无可分析数据");
        assertThat(studentNoDataResp.getDashboard()).isSameAs(noDataDashboard);

        AgentAnalysisOutcome coachNoData = new AgentAnalysisOutcome(
                202L, "COACH", "COACH_TEACHING", "coach_teaching_graph",
                OutcomeState.NO_DATA, noDataDashboard,
                AgentAnalysisOutcome.Delivery.of("暂无名下学员数据", ""),
                new AgentAnalysisOutcome.FactView("TEACHING_PLAN", null, null, List.of(), List.of()),
                List.of(), null, null);
        RoleAgentAnalysisResponse coachNoDataResp = RoleResponseAdapter.toRoleAgentAnalysisResponse(
                coachNoData,
                new RoleResponseAdapter.Context("TEACHING_PLAN", "NO_DATA", "本人名下", null,
                        List.of(), List.of(), null, List.of(), null, null, false));
        assertThat(coachNoDataResp.resultState()).isEqualTo("NO_DATA");
        assertThat(coachNoDataResp.degraded()).isFalse();

        AgentAnalysisOutcome schoolFailed = new AgentAnalysisOutcome(
                203L, "SCHOOL", "SCHOOL_OPERATION", "school_operation_graph",
                OutcomeState.FAILED, noDataDashboard,
                AgentAnalysisOutcome.Delivery.emptyDelivery(),
                new AgentAnalysisOutcome.FactView("OPERATION_OVERVIEW", null, null, List.of(), List.of()),
                List.of(), null, FailureView.from(FailureClassifier.classify(new SecurityException("denied"))));
        RoleAgentAnalysisResponse schoolFailedResp = RoleResponseAdapter.toRoleAgentAnalysisResponse(
                schoolFailed,
                new RoleResponseAdapter.Context("OPERATION_OVERVIEW", "ANALYZED", "本校", null,
                        List.of(), List.of(), null, List.of(), null, null, false));
        assertThat(schoolFailedResp.resultState()).isEqualTo("FAILED");
        assertThat(schoolFailedResp.degraded()).isTrue();
    }

    private static BusinessDashboardView sampleDashboard(String level, String headline) {
        return new BusinessDashboardView(
                new BusinessDashboardView.StatusBadge(level, "状态", headline),
                List.of(new BusinessDashboardView.MetricCard("k", "指标", "10", "项", "info", "说明")),
                List.of(),
                List.of(),
                List.of("定期复核记录"));
    }

    private static AdminDiagnosticView sampleDiagnosticView(Long runId) {
        return new AdminDiagnosticView(
                runId,
                "ADMIN",
                "ADMIN_GOVERNANCE",
                "admin_governance_graph",
                "SUCCEEDED",
                false,
                null,
                null,
                new AdminAgentRunObservabilityView.ModelInfo("qwen-plus", "GLOBAL", "ALL", 1, null),
                new AdminAgentRunObservabilityView.MetricsInfo(
                        null, null, null, null, null, 200L, 1, 1, 100L, 50L, null, "PROVIDER"),
                List.of(),
                false,
                List.of("author"),
                null,
                null);
    }
}
