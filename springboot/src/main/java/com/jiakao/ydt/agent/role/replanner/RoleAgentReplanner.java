package com.jiakao.ydt.agent.role.replanner;

import com.jiakao.ydt.agent.role.executor.RoleAgentExecutor;
import com.jiakao.ydt.agent.role.model.RoleAgentPlan;
import com.jiakao.ydt.agent.role.model.RoleAgentStep;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Builds at most one server-owned retry plan from retryable tool outcomes.
 *
 * <p><b>已退役（Task 11，{@code forRemoval}）</b>：角色入口已改为统一图执行服务，重试由
 * {@code AgentGraphResultAssembler} 的 final-author 重试缝承担，因此本类在生产链路上没有任何
 * 调用者，也不出现在任何正常或降级路径上（设计 §13.1）。</p>
 *
 * <p><b>只供测试夹具使用</b>：{@code RoleAgentReplannerTest} 等既有单元测试直接构造它。
 * 禁止把生产入口接回本类。</p>
 *
 * @deprecated 生产入口已改为统一图执行服务；本类仅供测试夹具使用，将在后续版本移除。
 */
@Deprecated(forRemoval = true)
@Component
public final class RoleAgentReplanner {

    public Optional<RoleAgentPlan> replan(
            RoleAgentPlan plan, RoleAgentExecutor.ExecutionResult result) {
        if (plan == null || result == null || plan.replanningRound() >= 1) {
            return Optional.empty();
        }

        List<RoleAgentExecutor.ToolOutcome> outcomes = result.outcomes();
        if (outcomes.stream().anyMatch(outcome ->
                outcome.status() == RoleAgentExecutor.ToolStatus.FORBIDDEN)) {
            return Optional.empty();
        }

        List<RoleAgentStep> retrySteps = new ArrayList<>();
        for (int index = 0; index < plan.steps().size(); index++) {
            if (index >= outcomes.size()) {
                break;
            }
            RoleAgentExecutor.ToolOutcome outcome = outcomes.get(index);
            if (!plan.steps().get(index).toolName().equals(outcome.toolName())) {
                continue;
            }
            if (isRetryable(outcome.status())) {
                retrySteps.add(new RoleAgentStep(
                        outcome.toolName(),
                        Map.of("periodDays", plan.periodDays(), "retry", true)));
            }
        }
        if (retrySteps.isEmpty()) {
            return Optional.empty();
        }

        return Optional.of(new RoleAgentPlan(
                plan.role(), plan.analysisType(), plan.periodDays(), retrySteps, 1));
    }

    private boolean isRetryable(RoleAgentExecutor.ToolStatus status) {
        return status == RoleAgentExecutor.ToolStatus.FAILED
                || status == RoleAgentExecutor.ToolStatus.SUCCEEDED_EMPTY
                || status == RoleAgentExecutor.ToolStatus.TIMEOUT;
    }
}
