package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.tool.GraphToolScope;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 学生本人 Scope 合同：只接受 {@code roleCode=STUDENT} 且有 id 的登录主体，
 * 只返回该 id 对应的本人范围，且范围只能来自服务端主体——调用方没有可以覆盖身份的入参。
 *
 * <p>Task 6 在此基础上追加 {@code windowDays -> periodDays} 规范化（缺省 90）与图链路
 * 身份标签；解析入参只有 {@link SecurityUser} 与可选的 {@code windowDays}，客户端
 * {@code studentId}/{@code userId}/{@code tool}/{@code retries} 没有进入本记录的通道。</p>
 */
class StudentScopeTest {

    private final StudentAgentScopeResolver resolver = new StudentAgentScopeResolver();

    @Test
    void returnsOnlyTheAuthenticatedStudentThemselves() {
        StudentAgentScopeResolver.StudentScope scope = resolver.resolve(studentUser(42L));

        assertThat(scope.userId()).isEqualTo(42L);
        assertThat(scope.roleCode()).isEqualTo("STUDENT");
        assertThat(scope.scopeLabel()).isNotBlank();
        assertThat(scope.toolScope()).isEqualTo(GraphToolScope.STUDENT_DRIVING);
    }

    @Test
    void normalizesWindowDaysIntoPeriodDaysUsingTheBackendDefaultOfAFullYear() {
        // 2026-09-18：缺省 90 → 365。演示/测试库的数据长期不更新，90 天会把它们全部滤掉，
        // 于是 Agent 拿到空事实、只能报"暂无可分析数据"。缺省取满上限后四个角色都能读到真实数据。
        assertThat(StudentAgentScopeResolver.DEFAULT_PERIOD_DAYS).isEqualTo(365);

        assertThat(resolver.resolve(studentUser(42L)).periodDays()).isEqualTo(365);
        assertThat(resolver.resolve(studentUser(42L), null).periodDays()).isEqualTo(365);
        assertThat(resolver.resolve(studentUser(42L), 30).periodDays()).isEqualTo(30);
        assertThat(resolver.resolve(studentUser(42L), 1).periodDays()).isEqualTo(1);
        assertThat(resolver.resolve(studentUser(42L), 365).periodDays()).isEqualTo(365);

        // 越界的 windowDays 在适配层就被拒绝，不会被裁剪成某个合法值。
        assertThatThrownBy(() -> resolver.resolve(studentUser(42L), 0))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> resolver.resolve(studentUser(42L), 366))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void rejectsEveryNonStudentRoleInsteadOfFallingBackToSomeScope() {
        assertThatThrownBy(() -> resolver.resolve(user(42L, "COACH", true)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> resolver.resolve(user(42L, "SCHOOL", true)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> resolver.resolve(user(42L, "ADMIN", true)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void rejectsMissingIdentityAndDisabledAccounts() {
        assertThatThrownBy(() -> resolver.resolve(null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> resolver.resolve(user(null, "STUDENT", true)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> resolver.resolve(user(42L, "STUDENT", false)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> resolver.resolve(user(42L, null, true)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void scopeIsBuiltFromTheAuthenticatedUserOnlyAndNeverFromClientInput() {
        assertThat(Arrays.stream(StudentAgentScopeResolver.StudentScope.class.getRecordComponents())
                .map(component -> component.getName()))
                .containsExactly("userId", "roleCode", "scopeLabel", "periodDays");

        // 同一个 resolver 连续解析两个不同主体必须返回各自的范围（没有可被覆盖的共享状态）。
        assertThat(resolver.resolve(studentUser(1L)).userId()).isEqualTo(1L);
        assertThat(resolver.resolve(studentUser(2L)).userId()).isEqualTo(2L);
    }

    private static SecurityUser studentUser(Long id) {
        return user(id, "STUDENT", true);
    }

    private static SecurityUser user(Long id, String roleCode, boolean enabled) {
        return new SecurityUser(id, "tester", "", roleCode, null, enabled);
    }
}
