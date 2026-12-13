package com.jiakao.ydt.agent.assembly;

import com.jiakao.ydt.agent.graph.l2.StructuredAuthorContract;
import com.jiakao.ydt.agent.role.model.RoleAgentType;

/**
 * 四角色展示与结构契约差异配置（SPEC-06 FR-06-01 / §7）。
 *
 * <p>集中表达四角色仅有的结构/展示差异（是否有 {@code analysisType} 目录、
 * 是否强制末节完整性、是否严格仅聚合、默认领域与无数据文案），避免差异散落在多个装配器里。</p>
 */
public record RolePresentationProfile(
        String roleCode,
        RoleAgentType agentType,
        String graphId,
        String roleDisplayName,
        String domainLabel,
        String noDataHeadline,
        String finalSectionTitle,
        boolean completenessEnforced,
        boolean adminAggregateOnly) {

    public static final String STUDENT_FINAL_SECTION_TITLE = "## 下一步行动";

    private static final RolePresentationProfile STUDENT = new RolePresentationProfile(
            "STUDENT",
            null,
            StructuredAuthorContract.STUDENT_GRAPH_ID,
            "学员",
            "备考",
            "暂无模拟考试与错题记录，建议先完成一次全真模拟了解薄弱项",
            STUDENT_FINAL_SECTION_TITLE,
            true,
            false);

    private static final RolePresentationProfile COACH = new RolePresentationProfile(
            "COACH",
            RoleAgentType.COACH_TEACHING,
            StructuredAuthorContract.COACH_GRAPH_ID,
            "教练",
            "教学",
            "当前名下暂无可分析的学员记录，待学员产生练习或约练记录后再查看",
            null,
            false,
            false);

    private static final RolePresentationProfile SCHOOL = new RolePresentationProfile(
            "SCHOOL",
            RoleAgentType.SCHOOL_OPERATION,
            StructuredAuthorContract.SCHOOL_GRAPH_ID,
            "驾校",
            "运营",
            "当前驾校范围内暂无可分析的运营数据，待业务记录产生后再查看",
            null,
            false,
            false);

    private static final RolePresentationProfile ADMIN = new RolePresentationProfile(
            "ADMIN",
            RoleAgentType.ADMIN_GOVERNANCE,
            StructuredAuthorContract.ADMIN_GRAPH_ID,
            "管理员",
            "平台治理",
            "当前平台范围内暂无可分析的聚合数据",
            null,
            false,
            true);

    public static RolePresentationProfile forStudent() {
        return STUDENT;
    }

    public static RolePresentationProfile forAgentType(RoleAgentType agentType) {
        if (agentType == null) {
            return STUDENT;
        }
        return switch (agentType) {
            case COACH_TEACHING -> COACH;
            case SCHOOL_OPERATION -> SCHOOL;
            case ADMIN_GOVERNANCE -> ADMIN;
        };
    }

    public static RolePresentationProfile forGraphId(String graphId) {
        if (StructuredAuthorContract.STUDENT_GRAPH_ID.equals(graphId)) {
            return STUDENT;
        }
        if (StructuredAuthorContract.COACH_GRAPH_ID.equals(graphId)) {
            return COACH;
        }
        if (StructuredAuthorContract.SCHOOL_GRAPH_ID.equals(graphId)) {
            return SCHOOL;
        }
        if (StructuredAuthorContract.ADMIN_GRAPH_ID.equals(graphId)) {
            return ADMIN;
        }
        return STUDENT;
    }
}
