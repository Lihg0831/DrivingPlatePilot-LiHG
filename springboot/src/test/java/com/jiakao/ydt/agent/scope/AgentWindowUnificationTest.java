package com.jiakao.ydt.agent.scope;

import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * SPEC-02A FR-2A-01 / AC-2A-01:
 * Verifies single-source AgentWindowResolver and periodDays propagation into StudentScope and GraphToolContext.
 */
class AgentWindowUnificationTest {

    @ParameterizedTest
    @ValueSource(ints = {7, 30, 90, 180, 365})
    void resolverPreservesAllValidWindowsAndPropagatesThroughScopeAndToolContext(int requestedDays) {
        int resolved = AgentWindowResolver.resolve(requestedDays);
        assertThat(resolved).isEqualTo(requestedDays);

        StudentAgentScopeResolver scopeResolver = new StudentAgentScopeResolver();
        SecurityUser student = new SecurityUser(501L, "student_501", "", "STUDENT", 1L, true);
        StudentAgentScopeResolver.StudentScope scope = scopeResolver.resolve(student, resolved);
        assertThat(scope.periodDays()).isEqualTo(requestedDays);
        assertThat(scope.userId()).isEqualTo(501L);

        GraphToolCallbackFactory.GraphToolContext ctx = GraphToolCallbackFactory.GraphToolContext.of(
                "student_driving_graph", "STUDENT", null, scope, null, null, 1, "交通标志", null, resolved);
        assertThat(ctx.periodDays()).isEqualTo(requestedDays);
        assertThat(ctx.withCardWhitelist(java.util.List.of("MOCK_EXAM_STATS")).periodDays())
                .isEqualTo(requestedDays);
    }

    @Test
    void resolverRejectsOutOfRangeAndDefaultsNull() {
        assertThat(AgentWindowResolver.resolve(null)).isEqualTo(StudentAgentScopeResolver.DEFAULT_PERIOD_DAYS);
        assertThatThrownBy(() -> AgentWindowResolver.resolve(0)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> AgentWindowResolver.resolve(366)).isInstanceOf(BusinessException.class);
    }

    @Test
    void roleGraphToolContextCarriesExplicitPeriodDaysInsteadOfHardcodedDefault() {
        var roleScope = new com.jiakao.ydt.agent.role.scope.AgentScope(
                com.jiakao.ydt.agent.role.model.RoleAgentType.ADMIN_GOVERNANCE, null, null, "全平台");
        GraphToolCallbackFactory.GraphToolContext ctx = GraphToolCallbackFactory.GraphToolContext.of(
                "admin_governance_graph", "ADMIN", roleScope, null, null, null, null, "", null, 30);
        assertThat(ctx.periodDays()).isEqualTo(30);
        assertThat(ctx.withCardWhitelist(java.util.List.of("ADMIN_ENROLLMENT")).periodDays()).isEqualTo(30);
    }

    @Test
    void agentGraphRequestRetainsPeriodDaysAcrossAllFiveStandardWindows() {
        for (int days : new int[]{7, 30, 90, 180, 365}) {
            AgentGraphRequest req = AgentGraphRequest.forStudent("STUDY_PLAN", "强化交通标志", days, 1, 3);
            assertThat(req.periodDays()).isEqualTo(days);
        }
    }
}
