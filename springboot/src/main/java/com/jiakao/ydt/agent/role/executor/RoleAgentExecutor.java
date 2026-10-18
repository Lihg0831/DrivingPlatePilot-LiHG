package com.jiakao.ydt.agent.role.executor;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.model.RoleAgentPlan;
import com.jiakao.ydt.agent.role.model.RoleAgentStep;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Executes a server-owned role-Agent plan in order within its execution budget.
 *
 * <p><b>已退役（Task 11，{@code forRemoval}）</b>：角色入口已改为统一图执行服务，事实读取由
 * 执行服务按目录固定工具集完成、授权由图链路四道门完成，因此本类在生产链路上没有任何调用者，
 * 也不出现在任何正常或降级路径上（设计 §13.1）。</p>
 *
 * <p><b>只供测试夹具使用</b>：{@code RoleAgentExecutorTest} 等既有单元测试直接构造它。
 * 禁止把生产入口接回本类。</p>
 *
 * @deprecated 生产入口已改为统一图执行服务；本类仅供测试夹具使用，将在后续版本移除。
 */
@Deprecated(forRemoval = true)
@Component
public final class RoleAgentExecutor {

    private static final String FACT_READ_FAILURE = "事实读取失败";
    private static final String FORBIDDEN_TOOL = "当前角色不允许该 Tool";
    private static final String EXECUTION_TIMEOUT = "执行时间不足";

    private final RoleAgentToolRegistry registry;

    public RoleAgentExecutor(RoleAgentToolRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    public ExecutionResult execute(RoleAgentPlan plan,
                                   RoleAgentToolContext baseContext,
                                   long deadlineNanos) {
        return execute(plan, baseContext, deadlineNanos, plan.steps().size());
    }

    public ExecutionResult execute(RoleAgentPlan plan,
                                   RoleAgentToolContext baseContext,
                                   long deadlineNanos,
                                   int maxToolCalls) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(baseContext, "baseContext");
        List<RoleAgentFactBundle> facts = new ArrayList<>();
        List<AiAgentToolTrace> traces = new ArrayList<>();
        List<ToolOutcome> outcomes = new ArrayList<>();
        int toolCallCount = 0;

        for (int index = 0; index < plan.steps().size(); index++) {
            RoleAgentStep step = plan.steps().get(index);
            if (toolCallCount >= maxToolCalls || System.nanoTime() >= deadlineNanos) {
                addTimeouts(plan, index, traces, outcomes);
                break;
            }

            toolCallCount++;
            try {
                RoleAgentFactBundle fact = registry.execute(
                        step.toolName(), baseContext.forRetry(step.retry()));
                if (fact != null) {
                    facts.add(fact);
                }
                ToolStatus status = fact == null || fact.isEmpty()
                        ? ToolStatus.SUCCEEDED_EMPTY : ToolStatus.SUCCEEDED;
                outcomes.add(new ToolOutcome(step.toolName(), status));
                traces.add(new AiAgentToolTrace(step.toolName(), status.name(), null));
            } catch (BusinessException exception) {
                ToolStatus status = exception.getCode() == 403
                        ? ToolStatus.FORBIDDEN : ToolStatus.FAILED;
                outcomes.add(new ToolOutcome(step.toolName(), status));
                String error = status == ToolStatus.FORBIDDEN ? FORBIDDEN_TOOL : FACT_READ_FAILURE;
                traces.add(new AiAgentToolTrace(step.toolName(), status.name(), error));
            } catch (RuntimeException exception) {
                outcomes.add(new ToolOutcome(step.toolName(), ToolStatus.FAILED));
                traces.add(new AiAgentToolTrace(step.toolName(), ToolStatus.FAILED.name(), FACT_READ_FAILURE));
            }
        }

        return new ExecutionResult(plan, facts, traces, outcomes, toolCallCount);
    }

    private void addTimeouts(RoleAgentPlan plan,
                              int firstIndex,
                              List<AiAgentToolTrace> traces,
                              List<ToolOutcome> outcomes) {
        for (int index = firstIndex; index < plan.steps().size(); index++) {
            String toolName = plan.steps().get(index).toolName();
            outcomes.add(new ToolOutcome(toolName, ToolStatus.TIMEOUT));
            traces.add(new AiAgentToolTrace(toolName, ToolStatus.TIMEOUT.name(), EXECUTION_TIMEOUT));
        }
    }

    public enum ToolStatus {
        SUCCEEDED, SUCCEEDED_EMPTY, FORBIDDEN, FAILED, TIMEOUT
    }

    public record ToolOutcome(String toolName, ToolStatus status) {
    }

    public record ExecutionResult(
            RoleAgentPlan plan,
            List<RoleAgentFactBundle> facts,
            List<AiAgentToolTrace> traces,
            List<ToolOutcome> outcomes,
            int toolCallCount) {

        public ExecutionResult {
            facts = List.copyOf(facts == null ? List.of() : facts);
            traces = List.copyOf(traces == null ? List.of() : traces);
            outcomes = List.copyOf(outcomes == null ? List.of() : outcomes);
        }

        public List<String> toolNames() {
            return plan.steps().stream().map(RoleAgentStep::toolName).toList();
        }

        public List<String> failedTools() {
            return outcomes.stream()
                    .filter(outcome -> outcome.status() == ToolStatus.FAILED
                            || outcome.status() == ToolStatus.SUCCEEDED_EMPTY
                            || outcome.status() == ToolStatus.TIMEOUT)
                    .map(ToolOutcome::toolName)
                    .toList();
        }
    }
}
