package com.jiakao.ydt.agent.role.scope;

import com.jiakao.ydt.agent.graph.tool.GraphToolScope;
import com.jiakao.ydt.agent.role.model.RoleAgentType;

import java.util.Objects;

/** Server-derived data boundary for one role-Agent execution. */
public record AgentScope(
        RoleAgentType agentType,
        Long schoolId,
        Long coachId,
        String scopeLabel
) {
    public AgentScope {
        Objects.requireNonNull(agentType, "agentType");
        Objects.requireNonNull(scopeLabel, "scopeLabel");
    }

    /**
     * 图链路工具授权使用的身份标签（Task 6）。
     *
     * <p>它是本记录四个组件的纯函数：授权只看「当前身份是谁」，不看 {@code analysisType}、
     * 周期或提示词。角色与标签一一对应，所以不存在把教练范围误授权成管理员工具的可能。</p>
     */
    public GraphToolScope toolScope() {
        return GraphToolScope.forAgentType(agentType);
    }
}
