package com.jiakao.ydt.agent.role.tool;

import com.jiakao.ydt.agent.role.model.RoleAgentType;

import java.util.Objects;

/**
 * 角色只读事实工具的数据表定义（T6-6 去重后的单一真相）。
 *
 * @param name       工具名（与 {@code RoleAgentAnalysisType} 声明一致）
 * @param owner      唯一归属的角色 Agent 类型
 * @param legacyFact 是否为旧版汇总事实工具（{@code COACH_FACTS} / {@code SCHOOL_FACTS} / {@code ADMIN_FACTS}）
 */
public record RoleToolDefinition(
        String name,
        RoleAgentType owner,
        boolean legacyFact) {

    public RoleToolDefinition(String name, RoleAgentType owner) {
        this(name, owner, false);
    }

    public RoleToolDefinition {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name 不能为空");
        }
        Objects.requireNonNull(owner, "owner");
    }
}
