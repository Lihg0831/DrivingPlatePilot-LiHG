package com.jiakao.ydt.agent.role.service;

import com.jiakao.ydt.agent.graph.GraphExecutionFixtures;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisRequest;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentPlan;
import com.jiakao.ydt.agent.role.model.RoleAgentStep;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.agent.role.executor.RoleAgentExecutor;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 角色入口（Task 11 之后）只拥有：服务端角色目录校验、focus 的脱敏/限长、
 * 以及"用服务端图 ID 构造请求并透传结果"。
 *
 * <p>图运行、角色开关、Scope 解析、事实读取、事实门禁与运行记录由
 * {@code AgentGraphExecutionServiceTest} 用真实图链路覆盖；这里锁定入口交给执行服务的请求
 * 形状与受控失败。</p>
 *
 * <p><b>Task 11 删除了的断言</b>：旧 Runtime 的 planner/executor/replanner 编排、
 * narrative 增强、工具调用预算与超时轨迹已经退役（六类旧编排 {@code forRemoval}），
 * 相应行为现在由图链路的护栏/装配器承担，因此对它们的断言不再有对应实现。</p>
 */
class RoleAgentRuntimeTest {

    private RoleAgentProfileRegistry profiles;
    private AgentGraphExecutionService executionService;
    private RoleAgentRuntime runtime;
    private SecurityUser coach;

    @BeforeEach
    void setUp() {
        profiles = new RoleAgentProfileRegistry();
        executionService = mock(AgentGraphExecutionService.class);
        runtime = new RoleAgentRuntime(profiles, executionService);
        coach = new SecurityUser(7L, "coach", "", "COACH", 11L, true);
    }

    // ------------------------------------------------------------------
    // Task 4 的共享夹具合同（与入口改动无关，原样保留）
    // ------------------------------------------------------------------

    @Test
    void sharedFixturesMatchTheTaskFourExactContract() {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 8, 10, 0);

        RoleAgentPlan plan = com.jiakao.ydt.agent.role.RoleAgentTestFixtures.plan(
                "SCHOOL_COACH_REVIEWS", "SCHOOL_STUDENT_THEORY", "SCHOOL_ENROLLMENT_FUNNEL");
        assertThat(plan.role()).isEqualTo(RoleAgentType.SCHOOL_OPERATION);
        assertThat(plan.analysisType()).isEqualTo(RoleAgentAnalysisType.OPERATIONS_PULSE);
        assertThat(plan.periodDays()).isEqualTo(30);
        assertThat(plan.replanningRound()).isZero();
        assertThat(plan.steps()).extracting(RoleAgentStep::toolName)
                .containsExactly("SCHOOL_COACH_REVIEWS", "SCHOOL_STUDENT_THEORY", "SCHOOL_ENROLLMENT_FUNNEL");
        assertThat(plan.steps()).allSatisfy(step -> assertThat(step.input())
                .containsExactlyInAnyOrderEntriesOf(Map.of("periodDays", 30, "retry", false)));

        RoleAgentAnalysisRequest request = com.jiakao.ydt.agent.role.RoleAgentTestFixtures
                .request("OPERATIONS_PULSE", 30, "关注理论与评价");
        assertThat(request).isEqualTo(new RoleAgentAnalysisRequest(
                "OPERATIONS_PULSE", 30, "关注理论与评价"));

        RoleAgentFactBundle school = com.jiakao.ydt.agent.role.RoleAgentTestFixtures.schoolFacts();
        assertThat(school.analysisType()).isEqualTo(RoleAgentAnalysisType.OPERATIONS_PULSE);
        assertThat(school.studentRisks()).isEmpty();
        assertThat(school.coachLoads()).isEmpty();
        assertThat(school.aggregates()).isEmpty();
        assertThat(school.theoryPractice()).containsExactly(
                new com.jiakao.ydt.agent.role.facts.RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 1, 6, new BigDecimal("82.5"), 86,
                        new BigDecimal("83.3"), 3, asOf, asOf),
                new com.jiakao.ydt.agent.role.facts.RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 4, 4, new BigDecimal("78.0"), 80,
                        new BigDecimal("75.0"), 2, asOf, asOf));
        assertThat(school.coachReviews()).containsExactly(
                new com.jiakao.ydt.agent.role.facts.RoleAgentFactRows.CoachReviewRow(
                        "教练甲", 12, new BigDecimal("4.6"), new BigDecimal("4.7"), asOf));
        assertThat(school.caveats()).isEmpty();
        assertThat(school.dataAsOf()).isEqualTo(asOf);

        RoleAgentFactBundle coachFacts = com.jiakao.ydt.agent.role.RoleAgentTestFixtures.coachFacts();
        assertThat(coachFacts.studentRisks()).containsExactly(
                new com.jiakao.ydt.agent.role.facts.RoleAgentFactRows.CoachStudentRiskRow(
                        "学员甲", 2, null, null, "SUBJECT1", 55, "PENDING", true, asOf));
        assertThat(coachFacts.theoryPractice()).containsExactly(
                new com.jiakao.ydt.agent.role.facts.RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 1, 6, new BigDecimal("58.0"), 55,
                        new BigDecimal("50.0"), 5, asOf, asOf),
                new com.jiakao.ydt.agent.role.facts.RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 4, 3, new BigDecimal("76.0"), 76,
                        new BigDecimal("66.7"), 1, asOf, asOf));
        assertThat(coachFacts.coachLoads()).isEmpty();
        assertThat(coachFacts.aggregates()).isEmpty();
        assertThat(coachFacts.coachReviews()).isEmpty();
        assertThat(coachFacts.caveats()).containsExactly(
                "科目数据来自模拟考试和错题本，不能代表全部刷题记录");
        assertThat(coachFacts.dataAsOf()).isEqualTo(asOf);

        RoleAgentFactBundle admin = com.jiakao.ydt.agent.role.RoleAgentTestFixtures.adminFacts();
        assertThat(admin.aggregates()).containsExactly(
                new com.jiakao.ydt.agent.role.facts.RoleAgentFactRows.AggregateRow(
                        "school_onboarding", "ACTIVE", 8, asOf),
                new com.jiakao.ydt.agent.role.facts.RoleAgentFactRows.AggregateRow(
                        "coach_onboarding", "ACTIVE", 24, asOf),
                new com.jiakao.ydt.agent.role.facts.RoleAgentFactRows.AggregateRow(
                        "student_enrollment", "ACTIVE", 320, asOf));
        assertThat(admin.studentRisks()).isEmpty();
        assertThat(admin.coachLoads()).isEmpty();
        assertThat(admin.theoryPractice()).isEmpty();
        assertThat(admin.coachReviews()).isEmpty();
        assertThat(admin.caveats()).isEmpty();
        assertThat(admin.dataAsOf()).isEqualTo(asOf);

        RoleAgentExecutor.ExecutionResult execution = com.jiakao.ydt.agent.role.RoleAgentTestFixtures
                .execution(plan, school);
        assertThat(execution.plan()).isSameAs(plan);
        assertThat(execution.facts()).containsExactly(school);
        assertThat(execution.traces()).extracting(AiAgentToolTrace::tool)
                .containsExactly("SCHOOL_COACH_REVIEWS", "SCHOOL_STUDENT_THEORY", "SCHOOL_ENROLLMENT_FUNNEL");
        assertThat(execution.outcomes()).extracting(RoleAgentExecutor.ToolOutcome::toolName)
                .containsExactly("SCHOOL_COACH_REVIEWS", "SCHOOL_STUDENT_THEORY", "SCHOOL_ENROLLMENT_FUNNEL");
        assertThat(execution.outcomes()).extracting(RoleAgentExecutor.ToolOutcome::status)
                .containsOnly(RoleAgentExecutor.ToolStatus.SUCCEEDED);
        assertThat(execution.toolCallCount()).isEqualTo(3);
    }

    // ------------------------------------------------------------------
    // 服务端请求构造
    // ------------------------------------------------------------------

    @Test
    void mapsEachRoleToItsServerOwnedGraphAndGoal() {
        RoleAgentAnalysisRequest request = new RoleAgentAnalysisRequest("TEACHING_PLAN", 30, "关注风险");
        when(executionService.executeSync(any(), any())).thenReturn(
                GraphExecutionFixtures.roleExecution(9001L, "coach_teaching_graph",
                        "COACH", "COACH_TEACHING", com.jiakao.ydt.agent.role.RoleAgentTestFixtures
                                .response("固定摘要")));

        runtime.analyze(coach, request);

        AgentGraphRequest captured = capturedRequest();
        assertThat(captured.graphId()).isEqualTo("coach_teaching_graph");
        assertThat(captured.agentType()).isEqualTo("COACH_TEACHING");
        assertThat(captured.goal()).isEqualTo("TEACHING_PLAN");
        assertThat(captured.analysisType()).isEqualTo("TEACHING_PLAN");
        assertThat(captured.periodDays()).isEqualTo(30);
        assertThat(captured.input()).isEqualTo("关注风险");
    }

    @Test
    void schoolAndAdminKeepTheirOwnGraphs() {
        SecurityUser school = new SecurityUser(8L, "school", "", "SCHOOL", 11L, true);
        SecurityUser admin = new SecurityUser(9L, "admin", "", "ADMIN", null, true);
        when(executionService.executeSync(any(), any())).thenReturn(
                GraphExecutionFixtures.roleExecution(1L, "school_operation_graph",
                        "SCHOOL", "SCHOOL_OPERATION", null));

        runtime.analyze(school, new RoleAgentAnalysisRequest("OPERATIONS_PULSE", 30, null));
        assertThat(capturedRequests().get(0).graphId()).isEqualTo("school_operation_graph");

        when(executionService.executeSync(any(), any())).thenReturn(
                GraphExecutionFixtures.roleExecution(2L, "admin_governance_graph",
                        "ADMIN", "ADMIN_GOVERNANCE", null));
        runtime.analyze(admin, new RoleAgentAnalysisRequest("PLATFORM_PULSE", 30, null));
        assertThat(capturedRequests().get(1).graphId()).isEqualTo("admin_governance_graph");
    }

    @Test
    void returnsTheExecutionServiceResponseUnchanged() {
        RoleAgentAnalysisResponse expected = com.jiakao.ydt.agent.role.RoleAgentTestFixtures
                .response("执行服务给出的摘要");
        when(executionService.executeSync(any(), any())).thenReturn(
                GraphExecutionFixtures.roleExecution(9001L, "coach_teaching_graph",
                        "COACH", "COACH_TEACHING", expected));

        RoleAgentAnalysisResponse response = runtime.analyze(
                coach, new RoleAgentAnalysisRequest("STUDENT_RISK_REVIEW", 30, null));

        assertThat(response).isSameAs(expected);
        verify(executionService).executeSync(same(coach), any());
    }

    // ------------------------------------------------------------------
    // 受控失败
    // ------------------------------------------------------------------

    @Test
    void rejectsAnEmptyRequestWithoutTouchingTheExecutionService() {
        assertThatThrownBy(() -> runtime.analyze(coach, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能为空");
        verify(executionService, never()).executeSync(any(), any());
    }

    @Test
    void rejectsRolesOutsideTheServerCatalogue() {
        assertThatThrownBy(() -> runtime.analyze(
                new SecurityUser(1L, "student", "", "STUDENT", null, true),
                new RoleAgentAnalysisRequest("STUDENT_RISK_REVIEW", 30, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未授权");
        verify(executionService, never()).executeSync(any(), any());
    }

    @Test
    void rejectsAnalysisTypesOutsideTheRoleCatalogue() {
        assertThatThrownBy(() -> runtime.analyze(
                coach, new RoleAgentAnalysisRequest("PLATFORM_PULSE", 30, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不允许该分析任务");
        verify(executionService, never()).executeSync(any(), any());
    }

    // ------------------------------------------------------------------
    // focus 只作为脱敏后的图输入
    // ------------------------------------------------------------------

    @Test
    void forwardsTheRedactedAndBoundedFocusAsGraphInput() {
        when(executionService.executeSync(any(), any())).thenReturn(
                GraphExecutionFixtures.roleExecution(1L, "coach_teaching_graph",
                        "COACH", "COACH_TEACHING", null));

        runtime.analyze(coach, new RoleAgentAnalysisRequest(
                "STUDENT_RISK_REVIEW", 30, "13800138000\n关注 风险"));

        AgentGraphRequest captured = capturedRequest();
        assertThat(captured.input()).doesNotContain("13800138000").contains("关注 风险");
    }

    private AgentGraphRequest capturedRequest() {
        return capturedRequests().get(0);
    }

    private List<AgentGraphRequest> capturedRequests() {
        ArgumentCaptor<AgentGraphRequest> captor = ArgumentCaptor.forClass(AgentGraphRequest.class);
        verify(executionService, org.mockito.Mockito.atLeastOnce()).executeSync(any(), captor.capture());
        return captor.getAllValues();
    }
}
