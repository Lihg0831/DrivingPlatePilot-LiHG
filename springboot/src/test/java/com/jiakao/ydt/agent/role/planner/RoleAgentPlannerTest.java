package com.jiakao.ydt.agent.role.planner;

import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentPlan;
import com.jiakao.ydt.agent.role.model.RoleAgentStep;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoleAgentPlannerTest {

    private final RoleAgentPlanner planner = new RoleAgentPlanner();
    private final RoleAgentProfileRegistry profiles = new RoleAgentProfileRegistry();

    @Test
    void coachPlansUseOnlyTheFixedTheoryWeaknessAndReadinessTools() {
        assertTools(RoleAgentType.COACH_TEACHING, RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 365,
                "COACH_THEORY_STATS", "COACH_THEORY_WEAKNESS", "COACH_READINESS");
        assertTools(RoleAgentType.COACH_TEACHING, RoleAgentAnalysisType.TEACHING_PLAN, 365,
                "COACH_THEORY_STATS", "COACH_THEORY_WEAKNESS", "COACH_READINESS");
        assertTools(RoleAgentType.COACH_TEACHING, RoleAgentAnalysisType.EXAM_READINESS, 365,
                "COACH_THEORY_STATS", "COACH_THEORY_WEAKNESS", "COACH_READINESS");
    }

    @Test
    @SuppressWarnings("unchecked")
    void canonicalAnalysisDirectoryDrivesPlanProfileAndToolOwnerMappings() throws Exception {
        Method fixedToolNamesMethod = RoleAgentAnalysisType.class.getMethod("fixedToolNames");

        for (RoleAgentAnalysisType analysisType : RoleAgentAnalysisType.values()) {
            List<String> canonicalTools = canonicalTools(fixedToolNamesMethod, analysisType);

            assertThat(canonicalTools).isNotEmpty();
            assertThat(RoleAgentPlan.fixedToolNamesFor(analysisType))
                    .containsExactlyElementsOf(canonicalTools);
            assertThat(RoleAgentPlan.ownerOf(analysisType.toolName()))
                    .isEqualTo(analysisType.roleAgentType());
            assertThat(canonicalTools)
                    .allSatisfy(toolName -> assertThat(RoleAgentPlan.ownerOf(toolName))
                            .isEqualTo(analysisType.roleAgentType()));
        }

        List<String> expectedCoachTools = new java.util.ArrayList<>();
        for (RoleAgentAnalysisType analysisType : RoleAgentAnalysisType.forAgent(RoleAgentType.COACH_TEACHING)) {
            expectedCoachTools.add(analysisType.toolName());
            expectedCoachTools.addAll(canonicalTools(fixedToolNamesMethod, analysisType));
        }
        assertThat(profiles.allowedTools(profiles.profileFor(RoleAgentType.COACH_TEACHING)))
                .containsExactlyInAnyOrderElementsOf(expectedCoachTools.stream().distinct().toList());
    }

    @SuppressWarnings("unchecked")
    private List<String> canonicalTools(Method method, RoleAgentAnalysisType analysisType) {
        try {
            return (List<String>) method.invoke(analysisType);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("canonical Tool directory is unavailable", error);
        }
    }

    @Test
    void schoolPlansUseTheFixedToolSetForEachBusinessAnalysis() {
        assertTools(RoleAgentType.SCHOOL_OPERATION, RoleAgentAnalysisType.OPERATIONS_PULSE, 365,
                "SCHOOL_COACH_REVIEWS", "SCHOOL_STUDENT_THEORY", "SCHOOL_ENROLLMENT_FUNNEL");
        assertTools(RoleAgentType.SCHOOL_OPERATION, RoleAgentAnalysisType.COACH_LOAD_REVIEW, 365,
                "SCHOOL_COACH_REVIEWS", "SCHOOL_COACH_LOAD");
        assertTools(RoleAgentType.SCHOOL_OPERATION, RoleAgentAnalysisType.STUDENT_PROGRESS_RISK, 365,
                "SCHOOL_STUDENT_THEORY", "SCHOOL_ENROLLMENT_FUNNEL");
    }

    @Test
    void adminPlansUseTheFixedOnboardingEnrollmentQualityAndGovernanceTools() {
        // ADMIN_DATA_QUALITY 也在平台总览的工具集里：平台治理报告必然引用"报名状态滞留
        // （stale_enrollment）"这类**数据质量**结论，而该事实只由数据质量工具产出
        //（2026-09-18，线上 run 221 的「数据时效性异常」曾因此被判成事实外内容而降级）。
        assertTools(RoleAgentType.ADMIN_GOVERNANCE, RoleAgentAnalysisType.PLATFORM_PULSE, 365,
                "ADMIN_ONBOARDING", "ADMIN_ENROLLMENT", "ADMIN_DATA_QUALITY");
        assertTools(RoleAgentType.ADMIN_GOVERNANCE, RoleAgentAnalysisType.DATA_QUALITY_REVIEW, 365,
                "ADMIN_DATA_QUALITY");
        assertTools(RoleAgentType.ADMIN_GOVERNANCE, RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW, 365,
                "ADMIN_AI_GOVERNANCE");
    }

    @Test
    void planCarriesOnlyServerOwnedInputsAndCoversBothTheorySubjectsImplicitly() {
        RoleAgentPlan plan = planner.plan(
                RoleAgentType.COACH_TEACHING,
                RoleAgentAnalysisType.EXAM_READINESS,
                30);

        assertThat(plan.role()).isEqualTo(RoleAgentType.COACH_TEACHING);
        assertThat(plan.analysisType()).isEqualTo(RoleAgentAnalysisType.EXAM_READINESS);
        assertThat(plan.periodDays()).isEqualTo(30);
        assertThat(plan.replanningRound()).isZero();
        assertThat(plan.steps()).allSatisfy(step -> {
            assertThat(step.input()).containsOnlyKeys("periodDays", "retry");
            assertThat(step.input()).containsEntry("periodDays", 30);
            assertThat(step.input()).containsEntry("retry", false);
            assertThat(step.input()).doesNotContainKey("subject");
        });
    }

    @Test
    void plannerPublicApiDoesNotAcceptClientToolIdentityOrSqlArguments() throws Exception {
        Method planMethod = RoleAgentPlanner.class.getMethod(
                "plan", RoleAgentType.class, RoleAgentAnalysisType.class, int.class);

        assertThat(planMethod.getParameterTypes())
                .containsExactly(RoleAgentType.class, RoleAgentAnalysisType.class, int.class);
        assertThatThrownBy(() -> new RoleAgentStep(
                "COACH_THEORY_STATS", Map.of("subject", 1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RoleAgentStep(
                "COACH_THEORY_STATS", Map.of("sql", "select 1")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RoleAgentStep(
                "COACH_THEORY_STATS", Map.of("studentId", 7L)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RoleAgentStep(
                "CLIENT_SELECTED_TOOL", Map.of("periodDays", 30, "retry", false)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void planConstructorRequiresTheExactServerOwnedSequenceForEachAnalysis() {
        assertThatThrownBy(() -> new RoleAgentPlan(
                RoleAgentType.COACH_TEACHING,
                RoleAgentAnalysisType.EXAM_READINESS,
                30,
                List.of(
                        step("COACH_THEORY_STATS"),
                        step("COACH_READINESS"),
                        step("COACH_THEORY_WEAKNESS")),
                0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RoleAgentPlan(
                RoleAgentType.COACH_TEACHING,
                RoleAgentAnalysisType.EXAM_READINESS,
                30,
                List.of(
                        step("COACH_THEORY_STATS"),
                        step("COACH_THEORY_STATS"),
                        step("COACH_READINESS")),
                0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RoleAgentPlan(
                RoleAgentType.SCHOOL_OPERATION,
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                30,
                List.of(
                        step("SCHOOL_COACH_REVIEWS"),
                        step("SCHOOL_COACH_LOAD"),
                        step("SCHOOL_ENROLLMENT_FUNNEL")),
                0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RoleAgentPlan(
                RoleAgentType.SCHOOL_OPERATION,
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                30,
                List.of(
                        step("SCHOOL_COACH_REVIEWS"),
                        step("SCHOOL_STUDENT_THEORY"),
                        step("SCHOOL_ENROLLMENT_FUNNEL"),
                        step("SCHOOL_COACH_LOAD")),
                0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void retryPlansRequireAnOrderedNonEmptySubsetAndServerOwnedRetryFlags() {
        RoleAgentPlan retryPlan = new RoleAgentPlan(
                RoleAgentType.SCHOOL_OPERATION,
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                30,
                List.of(step("SCHOOL_STUDENT_THEORY", true)),
                1);

        assertThat(retryPlan.toolNames()).containsExactly("SCHOOL_STUDENT_THEORY");

        assertThatThrownBy(() -> new RoleAgentPlan(
                RoleAgentType.SCHOOL_OPERATION,
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                30,
                List.of(step("SCHOOL_STUDENT_THEORY", true),
                        step("SCHOOL_ENROLLMENT_FUNNEL", true),
                        step("SCHOOL_COACH_REVIEWS", true)),
                1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RoleAgentPlan(
                RoleAgentType.SCHOOL_OPERATION,
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                30,
                List.of(step("SCHOOL_STUDENT_THEORY", true),
                        step("SCHOOL_STUDENT_THEORY", true)),
                1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RoleAgentPlan(
                RoleAgentType.SCHOOL_OPERATION,
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                30,
                List.of(),
                1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RoleAgentPlan(
                RoleAgentType.SCHOOL_OPERATION,
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                30,
                List.of(step("SCHOOL_STUDENT_THEORY", false)),
                1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RoleAgentPlan(
                RoleAgentType.SCHOOL_OPERATION,
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                30,
                List.of(step("SCHOOL_COACH_REVIEWS", true),
                        step("SCHOOL_STUDENT_THEORY", false),
                        step("SCHOOL_ENROLLMENT_FUNNEL", true)),
                1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RoleAgentPlan(
                RoleAgentType.SCHOOL_OPERATION,
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                30,
                List.of(step("SCHOOL_COACH_REVIEWS", true),
                        step("SCHOOL_STUDENT_THEORY", true),
                        step("SCHOOL_ENROLLMENT_FUNNEL", true)),
                0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nullOrEmptyStepsAreRejectedAsInvalidPlans() {
        assertThatThrownBy(() -> new RoleAgentPlan(
                RoleAgentType.COACH_TEACHING,
                RoleAgentAnalysisType.EXAM_READINESS,
                30,
                null,
                0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RoleAgentPlan(
                RoleAgentType.COACH_TEACHING,
                RoleAgentAnalysisType.EXAM_READINESS,
                30,
                Collections.singletonList(null),
                0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void everyCanonicalPlanToolUsesTheRoleExpectedByItsRegistryEntry() {
        for (RoleAgentAnalysisType analysisType : RoleAgentAnalysisType.values()) {
            RoleAgentType role = analysisType.roleAgentType();
            RoleAgentPlan plan = planner.plan(role, analysisType, 30);

            for (String toolName : plan.toolNames()) {
                RoleAgentTool registeredTool = mock(RoleAgentTool.class);
                when(registeredTool.name()).thenReturn(toolName);
                when(registeredTool.owner()).thenReturn(role);

                new RoleAgentToolRegistry(List.of(registeredTool));
            }
        }
    }

    @Test
    void serverOwnedTheoryToolsDeclareBothTheorySubjectsWithoutClientSubjectInput() {
        assertThat(RoleAgentToolRegistry.serverOwnedTheorySubjects("COACH_THEORY_STATS"))
                .containsExactlyInAnyOrder(1, 4);
        assertThat(RoleAgentToolRegistry.serverOwnedTheorySubjects("COACH_THEORY_WEAKNESS"))
                .containsExactlyInAnyOrder(1, 4);
        assertThat(RoleAgentToolRegistry.serverOwnedTheorySubjects("COACH_READINESS"))
                .containsExactlyInAnyOrder(1, 4);
        assertThat(RoleAgentToolRegistry.serverOwnedTheorySubjects("SCHOOL_STUDENT_THEORY"))
                .containsExactlyInAnyOrder(1, 4);
        assertThatThrownBy(() -> RoleAgentToolRegistry.serverOwnedTheorySubjects("ADMIN_ENROLLMENT"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void rejectsRoleAnalysisMismatchesAndInvalidPeriods() {
        assertThatThrownBy(() -> planner.plan(
                RoleAgentType.COACH_TEACHING,
                RoleAgentAnalysisType.PLATFORM_PULSE,
                30))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> planner.plan(
                RoleAgentType.COACH_TEACHING,
                RoleAgentAnalysisType.TEACHING_PLAN,
                0))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> planner.plan(
                RoleAgentType.COACH_TEACHING,
                RoleAgentAnalysisType.TEACHING_PLAN,
                366))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void plansAndStepsAreImmutable() {
        RoleAgentPlan plan = planner.plan(
                RoleAgentType.SCHOOL_OPERATION,
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                30);

        assertThatThrownBy(() -> plan.steps().add(
                new RoleAgentStep("SCHOOL_COACH_REVIEWS", Map.of())))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> plan.steps().get(0).input().put("subject", 1))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void profilesExposeRoleSpecificAnalysisAndToolWhitelists() {
        assertThat(profiles.allowedTools(profiles.profileFor(RoleAgentType.COACH_TEACHING)))
                .containsExactlyInAnyOrder(
                        "COACH_FACTS", "COACH_THEORY_STATS", "COACH_THEORY_WEAKNESS", "COACH_READINESS");
        assertThat(profiles.allowedTools(profiles.profileFor(RoleAgentType.SCHOOL_OPERATION)))
                .containsExactlyInAnyOrder(
                        "SCHOOL_FACTS", "SCHOOL_COACH_REVIEWS", "SCHOOL_STUDENT_THEORY",
                        "SCHOOL_ENROLLMENT_FUNNEL", "SCHOOL_COACH_LOAD");
        assertThat(profiles.allowedTools(profiles.profileFor(RoleAgentType.ADMIN_GOVERNANCE)))
                .containsExactlyInAnyOrder(
                        "ADMIN_FACTS", "ADMIN_ONBOARDING", "ADMIN_ENROLLMENT",
                        "ADMIN_DATA_QUALITY", "ADMIN_AI_GOVERNANCE");
        assertThatThrownBy(() -> profiles.requireAnalysis(
                profiles.profileFor(RoleAgentType.COACH_TEACHING),
                RoleAgentAnalysisType.PLATFORM_PULSE.name()))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> profiles.allowedTools(new com.jiakao.ydt.agent.role.profile.RoleAgentProfile(
                RoleAgentType.COACH_TEACHING,
                RoleAgentAnalysisType.forAgent(RoleAgentType.COACH_TEACHING),
                "COACH_FACTS",
                Set.of("COACH_FACTS"))))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> new com.jiakao.ydt.agent.role.profile.RoleAgentProfile(
                RoleAgentType.COACH_TEACHING,
                RoleAgentAnalysisType.forAgent(RoleAgentType.COACH_TEACHING),
                "COACH_FACTS",
                Set.of("COACH_FACTS", "SCHOOL_FACTS")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> profiles.allowedTools(
                profiles.profileFor(RoleAgentType.COACH_TEACHING)).add("SCHOOL_FACTS"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void toolRegistryRejectsARegisteredToolOwnedByAnotherRole() {
        RoleAgentTool crossRoleTool = mock(RoleAgentTool.class);
        when(crossRoleTool.name()).thenReturn("SCHOOL_COACH_LOAD");
        when(crossRoleTool.owner()).thenReturn(RoleAgentType.COACH_TEACHING);

        assertThatThrownBy(() -> new RoleAgentToolRegistry(List.of(crossRoleTool)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("归属");
    }

    @Test
    void toolRegistryRejectsSameRoleToolsThatDoNotBelongToTheSelectedAnalysis() {
        RoleAgentTool schoolLoad = mock(RoleAgentTool.class);
        when(schoolLoad.name()).thenReturn("SCHOOL_COACH_LOAD");
        when(schoolLoad.owner()).thenReturn(RoleAgentType.SCHOOL_OPERATION);
        RoleAgentToolRegistry registry = new RoleAgentToolRegistry(List.of(schoolLoad));
        RoleAgentToolContext context = new RoleAgentToolContext(
                new AgentScope(RoleAgentType.SCHOOL_OPERATION, 11L, 31L, "当前驾校"),
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                30);

        assertThatThrownBy(() -> registry.execute("SCHOOL_COACH_LOAD", context))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不允许");
        verify(schoolLoad, never()).execute(context);
    }

    private void assertTools(
            RoleAgentType role,
            RoleAgentAnalysisType analysisType,
            int periodDays,
            String... expectedTools) {
        RoleAgentPlan plan = planner.plan(role, analysisType, periodDays);

        assertThat(plan.toolNames()).containsExactly(expectedTools);
        assertThat(plan.steps()).extracting(RoleAgentStep::toolName)
                .containsExactly(expectedTools);
    }

    private RoleAgentStep step(String toolName) {
        return step(toolName, false);
    }

    private RoleAgentStep step(String toolName, boolean retry) {
        return new RoleAgentStep(toolName, Map.of("periodDays", 30, "retry", retry));
    }
}
