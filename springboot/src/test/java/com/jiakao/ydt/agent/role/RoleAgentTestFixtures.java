package com.jiakao.ydt.agent.role;

import com.jiakao.ydt.agent.role.executor.RoleAgentExecutor;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisRequest;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentPlan;
import com.jiakao.ydt.agent.role.model.RoleAgentStep;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Shared synthetic fixtures for the role-Agent Task 4 tests. */
public final class RoleAgentTestFixtures {

    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 9, 8, 10, 0);

    private RoleAgentTestFixtures() {
    }

    public static RoleAgentPlan plan(String... toolNames) {
        List<RoleAgentStep> steps = Arrays.stream(toolNames)
                .map(toolName -> new RoleAgentStep(
                        toolName, Map.of("periodDays", 30, "retry", false)))
                .toList();
        return new RoleAgentPlan(
                RoleAgentType.SCHOOL_OPERATION,
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                30,
                steps,
                0);
    }

    public static RoleAgentAnalysisRequest request(String analysisType, int periodDays, String focus) {
        return new RoleAgentAnalysisRequest(analysisType, periodDays, focus);
    }

    public static RoleAgentFactBundle schoolFacts() {
        List<RoleAgentFactRows.TheoryPracticeRow> theory = List.of(
                new RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 1, 6, new BigDecimal("82.5"), 86,
                        new BigDecimal("83.3"), 3, AS_OF, AS_OF),
                new RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 4, 4, new BigDecimal("78.0"), 80,
                        new BigDecimal("75.0"), 2, AS_OF, AS_OF));
        List<RoleAgentFactRows.CoachReviewRow> reviews = List.of(
                new RoleAgentFactRows.CoachReviewRow(
                        "教练甲", 12, new BigDecimal("4.6"), new BigDecimal("4.7"), AS_OF));
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(), List.of(), List.of(), theory, reviews, List.of(), AS_OF);
    }

    public static RoleAgentExecutor.ExecutionResult execution(
            RoleAgentPlan plan, RoleAgentFactBundle facts) {
        List<AiAgentToolTrace> traces = plan.steps().stream()
                .map(step -> new AiAgentToolTrace(step.toolName(), "SUCCEEDED", null))
                .toList();
        List<RoleAgentExecutor.ToolOutcome> outcomes = plan.steps().stream()
                .map(step -> new RoleAgentExecutor.ToolOutcome(
                        step.toolName(), RoleAgentExecutor.ToolStatus.SUCCEEDED))
                .toList();
        return new RoleAgentExecutor.ExecutionResult(
                plan, List.of(facts), traces, outcomes, plan.steps().size());
    }

    public static RoleAgentAnalysisResponse response(String summary) {
        List<AiAgentToolTrace> traces = List.of(
                new AiAgentToolTrace("SCHOOL_COACH_REVIEWS", "SUCCEEDED", null),
                new AiAgentToolTrace("SCHOOL_STUDENT_THEORY", "SUCCEEDED", null),
                new AiAgentToolTrace("SCHOOL_ENROLLMENT_FUNNEL", "SUCCEEDED", null));
        return new RoleAgentAnalysisResponse(
                99L,
                "SCHOOL_OPERATION",
                "OPERATIONS_PULSE",
                "ANALYZED",
                false,
                "本驾校运营数据",
                AS_OF,
                summary,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                traces,
                null);
    }

    public static RoleAgentFactBundle coachFacts() {
        RoleAgentFactRows.CoachStudentRiskRow risk = new RoleAgentFactRows.CoachStudentRiskRow(
                "学员甲", 2, null, null, "SUBJECT1", 55, "PENDING", true, AS_OF);
        List<RoleAgentFactRows.TheoryPracticeRow> theory = List.of(
                new RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 1, 6, new BigDecimal("58.0"), 55,
                        new BigDecimal("50.0"), 5, AS_OF, AS_OF),
                new RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 4, 3, new BigDecimal("76.0"), 76,
                        new BigDecimal("66.7"), 1, AS_OF, AS_OF));
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(risk), List.of(), List.of(), theory, List.of(),
                List.of("科目数据来自模拟考试和错题本，不能代表全部刷题记录"), AS_OF);
    }

    public static RoleAgentFactBundle adminFacts() {
        List<RoleAgentFactRows.AggregateRow> aggregates = List.of(
                new RoleAgentFactRows.AggregateRow("school_onboarding", "ACTIVE", 8, AS_OF),
                new RoleAgentFactRows.AggregateRow("coach_onboarding", "ACTIVE", 24, AS_OF),
                new RoleAgentFactRows.AggregateRow("student_enrollment", "ACTIVE", 320, AS_OF));
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(), aggregates, List.of(), List.of(), List.of(), AS_OF);
    }
}
