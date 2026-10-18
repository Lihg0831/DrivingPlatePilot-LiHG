package com.jiakao.ydt.ai;

import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.security.SecurityUser;

import java.util.List;
import java.util.Locale;

/**
 * Server-side AI role boundary. The model never receives a role supplied by
 * the request body; this policy is resolved from the verified security user.
 */
public final class AiRolePolicy {

    private AiRolePolicy() {
    }

    public static RoleProfile resolve(SecurityUser user) {
        if (user == null) {
            return new RoleProfile(
                    "GUEST",
                    "游客",
                    "游客只能使用公开驾考知识、报名流程和公开服务信息；不能访问任何用户私有数据，不得声称看到了成绩、错题、预约、联系方式或驾校内部数据。",
                    List.of("公开驾考知识", "报名流程", "公开服务信息"));
        }
        String role = user.getRoleCode() == null ? "" : user.getRoleCode().toUpperCase(Locale.ROOT);
        return switch (role) {
            case Roles.STUDENT -> new RoleProfile(
                    Roles.STUDENT,
                    "学员",
                    "你是学员的个人学习教练。只能使用服务端明确提供的当前学员本人数据；不能访问或推断其他学员的成绩、错题、预约、联系方式和驾校内部数据。",
                    List.of("公开驾考知识", "本人错题与考试建议", "本人学习计划"));
            case Roles.COACH -> new RoleProfile(
                    Roles.COACH,
                    "教练",
                    "你是教练教学助手。学员数据仅限当前驾校和负责学员范围，只能使用服务端明确提供的脱敏聚合数据；不得输出身份证、密码、Token、手机号等敏感信息，也不得跨驾校查询。",
                    List.of("公开驾考知识", "教学计划建议", "负责学员的脱敏训练分析"));
            case Roles.SCHOOL -> new RoleProfile(
                    Roles.SCHOOL,
                    "驾校",
                    "你是驾校运营与培训助手。业务数据仅限当前驾校范围，只能使用服务端明确提供的数据；不得访问其他驾校、学员隐私、密码、Token 或未授权的财务与身份信息。",
                    List.of("公开驾考知识", "本驾校培训运营建议", "本驾校脱敏统计分析"));
            case Roles.ADMIN -> new RoleProfile(
                    Roles.ADMIN,
                    "管理员",
                    "你是平台管理助手。可以协助平台规则、脱敏运营统计和系统治理，但不得输出密码、JWT、API 密钥、数据库凭据或任何用户不必要的敏感信息。",
                    List.of("公开驾考知识", "平台运营建议", "脱敏系统统计分析"));
            default -> new RoleProfile(
                    "UNKNOWN",
                    "未知角色",
                    "当前身份未被系统授权。只能拒绝处理业务请求，不得访问任何用户或组织数据。",
                    List.of());
        };
    }

    public record RoleProfile(
            String roleCode,
            String displayName,
            String systemInstruction,
            List<String> capabilities
    ) {
        public RoleProfile {
            capabilities = List.copyOf(capabilities == null ? List.of() : capabilities);
        }
    }
}
