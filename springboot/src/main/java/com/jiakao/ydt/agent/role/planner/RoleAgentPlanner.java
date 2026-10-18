package com.jiakao.ydt.agent.role.planner;

import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentPlan;
import com.jiakao.ydt.agent.role.model.RoleAgentStep;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfile;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Creates deterministic plans from server-owned role and analysis enums.
 *
 * <p><b>已退役（Task 11，{@code forRemoval}）</b>：角色入口
 * （{@code RoleAgentRuntime}）只构造服务端图 ID 并交给 {@code AgentGraphExecutionService}，
 * 合法的专家闭集由 {@code agent-graphs.yml} 决定，因此本类在生产链路上没有任何调用者，
 * 也不出现在任何正常或降级路径上（设计 §13.1）。</p>
 *
 * <p><b>只供测试夹具使用</b>：{@code RoleAgentPlannerTest} 等既有单元测试直接构造它。
 * 禁止把生产入口接回本类。</p>
 *
 * @deprecated 生产入口已改为统一图执行服务；本类仅供测试夹具使用，将在后续版本移除。
 */
@Deprecated(forRemoval = true)
@Component
public class RoleAgentPlanner {

    private final RoleAgentProfileRegistry profileRegistry;

    public RoleAgentPlanner() {
        this(new RoleAgentProfileRegistry());
    }

    @Autowired
    public RoleAgentPlanner(RoleAgentProfileRegistry profileRegistry) {
        this.profileRegistry = Objects.requireNonNull(profileRegistry, "profileRegistry");
    }

    public RoleAgentPlan plan(
            RoleAgentType role,
            RoleAgentAnalysisType analysisType,
            int periodDays) {
        if (periodDays < 1 || periodDays > 365) {
            throw new BusinessException("periodDays 必须在 1 到 365 之间");
        }

        RoleAgentProfile profile = profileRegistry.profileFor(role);
        if (analysisType == null) {
            throw new BusinessException("当前角色不允许该分析任务");
        }
        profileRegistry.requireAnalysis(profile, analysisType.name());
        List<String> toolNames = RoleAgentPlan.fixedToolNamesFor(analysisType);
        if (!profile.allowedToolNames().containsAll(toolNames)) {
            throw new BusinessException("当前角色不允许该 Tool");
        }

        List<RoleAgentStep> steps = toolNames.stream()
                .map(toolName -> new RoleAgentStep(
                        toolName, Map.of("periodDays", periodDays, "retry", false)))
                .toList();
        return new RoleAgentPlan(role, analysisType, periodDays, steps, 0);
    }
}
