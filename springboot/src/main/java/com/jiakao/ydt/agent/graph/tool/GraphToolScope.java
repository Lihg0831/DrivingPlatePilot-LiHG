package com.jiakao.ydt.agent.graph.tool;

import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;

import java.util.Locale;
import java.util.Objects;

/**
 * 图链路身份 Scope 的封闭集合（设计 §6.4 第三道门）。
 *
 * <p>它只回答两个问题：某个已解析身份的标签是什么，以及两个标签是否互相满足。
 * <strong>工具归属表不在本类型里</strong>——那是
 * {@link GraphToolCallbackFactory#requiredScope(String)} 的唯一职责（按工具名写死的
 * {@code switch}）。本类型刻意不再自带每个身份的 {@code toolNames()} 集合：两处各存一份
 * 归属表必然漂移。</p>
 *
 * <p>{@code KNOWLEDGE_SEARCH} 是公开题库知识证据（设计 §4.1），不参与业务事实归属表，但它同样
 * 要过完整四道门：{@code requiredScope} 对它返回 {@code null}，因此门 3 不附加业务身份要求，
 * 而门 1/2/4 照常生效。</p>
 */
public enum GraphToolScope {

    /** 学生本人范围。 */
    STUDENT_DRIVING,

    /** 教练本人名下且同校的学员范围。 */
    COACH_TEACHING,

    /** 当前驾校的聚合范围。 */
    SCHOOL_OPERATION,

    /** 平台聚合范围（不含个人明细）。 */
    ADMIN_GOVERNANCE;

    /** 学生角色码；与 {@code StudentAgentScopeResolver.STUDENT_ROLE_CODE} 一致。 */
    private static final String STUDENT_ROLE_CODE = "STUDENT";

    /** 该身份是否满足某个工具的要求；公开工具（{@code null} 要求）任何人都满足。 */
    public boolean matches(GraphToolScope required) {
        return required == null || this == required;
    }

    /** 没有业务事实归属的公开知识证据工具；任何身份都可访问。 */
    public static boolean requiresNoBusinessScope(String toolName) {
        return DrivingKnowledgeTool.NAME.equals(toolName);
    }

    /**
     * 由已解析的登录身份得到身份标签；学生不是角色 Agent 类型。
     *
     * <p>既接受角色码（{@code COACH}/{@code SCHOOL}/{@code ADMIN}），也接受
     * {@code AgentScope.toolScope()} 传进来的 agentType 名（{@code COACH_TEACHING} 等）。
     * 角色码的分派交给 {@link RoleAgentType}，避免两处各写一份映射而漂移。</p>
     */
    public static GraphToolScope forRoleCode(String roleCode) {
        if (roleCode == null) {
            throw new SecurityException("图工具链路不支持该角色身份");
        }
        String normalized = roleCode.trim().toUpperCase(Locale.ROOT);
        if (STUDENT_ROLE_CODE.equals(normalized)) {
            return STUDENT_DRIVING;
        }
        for (RoleAgentType roleType : RoleAgentType.values()) {
            if (roleType.agentType().equals(normalized)) {
                return forAgentType(roleType);
            }
        }
        try {
            return forAgentType(RoleAgentType.forRole(normalized));
        }
        catch (IllegalArgumentException ex) {
            throw new SecurityException("图工具链路不支持该角色身份");
        }
    }

    /** 角色 Agent 类型 -> 身份标签。 */
    public static GraphToolScope forAgentType(RoleAgentType roleType) {
        Objects.requireNonNull(roleType, "roleType");
        return switch (roleType) {
            case COACH_TEACHING -> COACH_TEACHING;
            case SCHOOL_OPERATION -> SCHOOL_OPERATION;
            case ADMIN_GOVERNANCE -> ADMIN_GOVERNANCE;
        };
    }

    /** 身份标签 -> 角色 Agent 类型；学生不算角色 Agent，返回 {@code null}。 */
    public static RoleAgentType agentTypeOf(GraphToolScope scope) {
        Objects.requireNonNull(scope, "scope");
        return switch (scope) {
            case COACH_TEACHING -> RoleAgentType.COACH_TEACHING;
            case SCHOOL_OPERATION -> RoleAgentType.SCHOOL_OPERATION;
            case ADMIN_GOVERNANCE -> RoleAgentType.ADMIN_GOVERNANCE;
            case STUDENT_DRIVING -> null;
        };
    }
}
