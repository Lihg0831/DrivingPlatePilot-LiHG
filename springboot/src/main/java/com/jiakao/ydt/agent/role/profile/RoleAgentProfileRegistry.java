package com.jiakao.ydt.agent.role.profile;

import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.common.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.Arrays;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Provides the fixed role-Agent profiles; clients cannot choose a Tool or agent type. */
@Component
public class RoleAgentProfileRegistry {

    private final Map<RoleAgentType, RoleAgentProfile> profiles = Arrays.stream(RoleAgentType.values())
            .collect(Collectors.toUnmodifiableMap(Function.identity(), RoleAgentProfileRegistry::buildProfile));

    private static RoleAgentProfile buildProfile(RoleAgentType agentType) {
        var analyses = RoleAgentAnalysisType.forAgent(agentType);
        if (analyses.isEmpty()) {
            throw new IllegalStateException("角色 Agent 缺少服务端分析目录: " + agentType);
        }
        return new RoleAgentProfile(agentType, analyses, analyses.get(0).factToolName());
    }

    public RoleAgentProfile profileFor(RoleAgentType agentType) {
        if (agentType == null) {
            throw new BusinessException(403, "当前角色未授权使用角色 Agent");
        }
        RoleAgentProfile profile = profiles.get(agentType);
        if (profile == null) {
            throw new BusinessException(403, "当前角色未授权使用角色 Agent");
        }
        return profile;
    }

    public RoleAgentProfile profileForRole(String roleCode) {
        try {
            return profileFor(RoleAgentType.forRole(roleCode));
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(403, "当前角色未授权使用角色 Agent");
        }
    }

    public RoleAgentAnalysisType requireAnalysis(RoleAgentProfile profile, String rawAnalysisType) {
        Objects.requireNonNull(profile, "profile");
        RoleAgentAnalysisType analysisType;
        try {
            analysisType = RoleAgentAnalysisType.valueOf(
                    Objects.requireNonNull(rawAnalysisType, "rawAnalysisType").trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new BusinessException("当前角色不允许该分析任务");
        }
        if (analysisType.roleAgentType() != profile.agentType()
                || !profile.analyses().contains(analysisType)) {
            throw new BusinessException("当前角色不允许该分析任务");
        }
        return analysisType;
    }

    public Set<String> allowedTools(RoleAgentProfile profile) {
        if (profile == null) {
            throw new BusinessException("当前角色未授权使用角色 Agent");
        }
        RoleAgentProfile registered = profiles.get(profile.agentType());
        if (registered == null || !registered.equals(profile)) {
            throw new BusinessException("当前角色不允许该 Tool");
        }
        return registered.allowedToolNames();
    }
}
