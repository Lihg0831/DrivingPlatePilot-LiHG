package com.jiakao.ydt.agent.assembly;

import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentCoverage;
import com.jiakao.ydt.agent.role.model.RoleAgentPublicFacts;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;

import java.time.LocalDateTime;

/**
 * 共享事实门禁与覆盖统计（SPEC-06 FR-06-02 / §7 / AC-06-02）。
 *
 * <p>作为全链路唯一的空事实判定与 {@link RoleAgentCoverage} 计算核心，消除
 * {@code RoleAgentResultAssembler}、{@code RoleAgentSituationAssembler}、
 * {@code BusinessDashboardAssembler} 与 {@code AgentGraphResultAssembler} 的重复判据。</p>
 */
public final class FactGate {

    private FactGate() {
    }

    /**
     * 角色范围是否无可用事实（管理员严格只看 {@code aggregates}，其余角色看整个 {@code facts}）。
     */
    public static boolean hasNoUsableFacts(AgentScope scope, RoleAgentFactBundle facts) {
        return hasNoUsableFacts(scope == null ? null : scope.agentType(), facts);
    }

    public static boolean hasNoUsableFacts(RoleAgentType agentType, RoleAgentFactBundle facts) {
        if (facts == null) {
            return true;
        }
        return agentType == RoleAgentType.ADMIN_GOVERNANCE
                ? facts.aggregates().isEmpty()
                : facts.isEmpty();
    }

    /**
     * 学员确定性取证快照是否无可用练习或错题事实。
     */
    public static boolean hasNoUsableFacts(DeterministicFactSnapshot.StudentFactsSnapshot snapshot) {
        if (snapshot == null) {
            return true;
        }
        return snapshot.empty() || hasNoUsableFacts(snapshot.examStats(), snapshot.wrongBook());
    }

    public static boolean hasNoUsableFacts(MockExamStatsTool.Stats examStats, WrongBookTool.Result wrongBook) {
        boolean hasHistory = examStats != null && examStats.hasHistory();
        int wrongCount = wrongBook == null ? 0 : wrongBook.questionCount();
        return !hasHistory && wrongCount == 0;
    }

    /**
     * 从服务端原始事实包计算 {@link RoleAgentCoverage}（绝不依赖模型输出）。
     */
    public static RoleAgentCoverage coverage(RoleAgentFactBundle facts) {
        if (facts == null) {
            return RoleAgentCoverage.empty();
        }
        int subjectOne = 0;
        int subjectFour = 0;
        for (RoleAgentFactRows.TheoryPracticeRow row : facts.theoryPractice()) {
            if (row == null || row.subject() == null) {
                continue;
            }
            if (row.subject() == 1) {
                subjectOne++;
            } else if (row.subject() == 4) {
                subjectFour++;
            }
        }
        return new RoleAgentCoverage(
                facts.studentRisks().size(),
                facts.coachLoads().size(),
                facts.aggregates().size(),
                facts.theoryPractice().size(),
                facts.coachReviews().size(),
                subjectOne,
                subjectFour,
                facts.dataAsOf());
    }

    /**
     * 从公开投影 {@link RoleAgentPublicFacts} 计算 {@link RoleAgentCoverage}。
     */
    public static RoleAgentCoverage coverage(RoleAgentPublicFacts publicFacts, LocalDateTime dataAsOf) {
        if (publicFacts == null) {
            return RoleAgentCoverage.empty();
        }
        int subjectOneRows = (int) publicFacts.theoryPractice().stream()
                .filter(row -> row.subject() == 1)
                .count();
        int subjectFourRows = (int) publicFacts.theoryPractice().stream()
                .filter(row -> row.subject() == 4)
                .count();
        return new RoleAgentCoverage(
                publicFacts.studentRisks().size(),
                publicFacts.coachLoads().size(),
                publicFacts.aggregates().size(),
                publicFacts.theoryPractice().size(),
                publicFacts.coachReviews().size(),
                subjectOneRows,
                subjectFourRows,
                dataAsOf);
    }
}
