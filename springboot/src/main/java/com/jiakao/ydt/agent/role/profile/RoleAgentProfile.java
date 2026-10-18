package com.jiakao.ydt.agent.role.profile;

import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Immutable server-owned task and Tool whitelist for one role-Agent type. */
public record RoleAgentProfile(
        RoleAgentType agentType,
        List<RoleAgentAnalysisType> analyses,
        String factToolName,
        Set<String> allowedToolNames
) {
    public RoleAgentProfile(
            RoleAgentType agentType,
            List<RoleAgentAnalysisType> analyses,
            String factToolName) {
        this(agentType, analyses, factToolName, defaultAllowedToolNames(agentType, factToolName));
    }

    public RoleAgentProfile {
        Objects.requireNonNull(agentType, "agentType");
        analyses = List.copyOf(Objects.requireNonNull(analyses, "analyses"));
        List<RoleAgentAnalysisType> expectedAnalyses = RoleAgentAnalysisType.forAgent(agentType);
        if (!analyses.equals(expectedAnalyses)) {
            throw new IllegalArgumentException("Profile analyses must match the fixed role-Agent task set");
        }
        String expectedToolName = expectedAnalyses.get(0).toolName();
        if (!expectedToolName.equals(factToolName)) {
            throw new IllegalArgumentException("factToolName must match the fixed role-Agent Tool");
        }
        Objects.requireNonNull(allowedToolNames, "allowedToolNames");
        allowedToolNames = Set.copyOf(allowedToolNames);
        if (allowedToolNames.isEmpty()
                || !allowedToolNames.contains(factToolName)
                || !fixedToolNamesFor(agentType).containsAll(allowedToolNames)) {
            throw new IllegalArgumentException("allowedToolNames must match the fixed role-Agent Tool whitelist");
        }
    }

    private static Set<String> defaultAllowedToolNames(
            RoleAgentType agentType,
            String factToolName) {
        if (agentType == null) {
            return Set.of(factToolName);
        }
        return fixedToolNamesFor(agentType);
    }

    private static Set<String> fixedToolNamesFor(RoleAgentType agentType) {
        LinkedHashSet<String> toolNames = new LinkedHashSet<>();
        for (RoleAgentAnalysisType analysisType : RoleAgentAnalysisType.forAgent(agentType)) {
            toolNames.addAll(analysisType.fixedToolNames());
            toolNames.add(analysisType.factToolName());
        }
        return Set.copyOf(toolNames);
    }
}
