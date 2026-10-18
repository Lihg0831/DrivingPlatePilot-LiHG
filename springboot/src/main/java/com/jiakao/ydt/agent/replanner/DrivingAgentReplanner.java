package com.jiakao.ydt.agent.replanner;

import com.jiakao.ydt.agent.executor.DrivingAgentExecutor;
import com.jiakao.ydt.agent.model.DrivingAgentPlan;
import com.jiakao.ydt.agent.model.DrivingAgentStep;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Creates at most one retry plan for failed or empty external evidence.
 *
 * <p><b>已退役（Task 11，{@code forRemoval}）</b>：学生入口已改为统一图执行服务，
 * 图链路的两次模型尝试由 {@code AgentGraphResultAssembler} 的 final-author 重试缝承担，
 * 因此本类在生产链路上没有任何调用者，也不出现在任何正常或降级路径上（设计 §13.1）。</p>
 *
 * <p><b>只供测试夹具使用</b>：禁止把生产入口接回本类。</p>
 *
 * @deprecated 生产入口已改为统一图执行服务；本类仅供测试夹具使用，将在后续版本移除。
 */
@Deprecated(forRemoval = true)
@Component
public class DrivingAgentReplanner {

    private final int maxReplans;

    public DrivingAgentReplanner() {
        this(1);
    }

    public DrivingAgentReplanner(int maxReplans) {
        this.maxReplans = Math.max(0, maxReplans);
    }

    public Optional<DrivingAgentPlan> replan(
            DrivingAgentPlan current,
            DrivingAgentExecutor.ExecutionResult result) {
        if (current == null || result == null || current.getReplanningRound() >= maxReplans
                || result.replanTargets().isEmpty()) {
            return Optional.empty();
        }
        Set<String> targets = new LinkedHashSet<>(result.replanTargets());
        List<DrivingAgentStep> retrySteps = new ArrayList<>();
        for (String target : targets) {
            current.getSteps().stream()
                    .filter(step -> target.equals(step.getTool()))
                    .findFirst()
                    .ifPresent(step -> {
                        Map<String, Object> input = new java.util.LinkedHashMap<>(step.getInput());
                        input.put("retry", true);
                        retrySteps.add(new DrivingAgentStep(target, input));
                    });
        }
        if (retrySteps.isEmpty()) {
            return Optional.empty();
        }
        retrySteps.add(new DrivingAgentStep("FINAL_ADVICE", Map.of("retry", true)));
        return Optional.of(new DrivingAgentPlan(
                current.getSubject(),
                current.getReason() + "；针对失败数据源进行一次受限重试",
                retrySteps,
                current.getReplanningRound() + 1));
    }
}
