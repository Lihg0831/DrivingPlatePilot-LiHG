package com.jiakao.ydt.agent.role.model;

import java.util.List;
import java.util.Objects;

/** Immutable, server-owned role-Agent plan. */
public record RoleAgentPlan(
        RoleAgentType role,
        RoleAgentAnalysisType analysisType,
        int periodDays,
        List<RoleAgentStep> steps,
        int replanningRound) {

    public RoleAgentPlan(
            RoleAgentType role,
            RoleAgentAnalysisType analysisType,
            int periodDays,
            List<RoleAgentStep> steps) {
        this(role, analysisType, periodDays, steps, 0);
    }

    public RoleAgentPlan {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(analysisType, "analysisType");
        if (analysisType.roleAgentType() != role) {
            throw new IllegalArgumentException("analysis type does not belong to role");
        }
        if (periodDays < 1 || periodDays > 365) {
            throw new IllegalArgumentException("periodDays must be in 1..365");
        }
        if (replanningRound < 0 || replanningRound > 1) {
            throw new IllegalArgumentException("invalid replanning round");
        }
        List<RoleAgentStep> rawSteps = steps == null ? List.of() : steps;
        if (rawSteps.isEmpty() || rawSteps.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("role-Agent plan must contain steps");
        }
        steps = List.copyOf(rawSteps);

        List<String> fixedToolNames = fixedToolNamesFor(analysisType);
        List<String> actualToolNames = steps.stream().map(RoleAgentStep::toolName).toList();
        boolean validSequence = replanningRound == 0
                ? fixedToolNames.equals(actualToolNames)
                : isOrderedNonEmptySubsequence(fixedToolNames, actualToolNames);
        if (!validSequence) {
            throw new IllegalArgumentException("steps must match the fixed analysis Tool sequence");
        }
        boolean expectedRetry = replanningRound > 0;
        if (steps.stream().anyMatch(step -> step.retry() != expectedRetry)) {
            throw new IllegalArgumentException("retry flag must match replanning round");
        }
        for (RoleAgentStep step : steps) {
            if (RoleAgentStep.ownerOf(step.toolName()) != role) {
                throw new IllegalArgumentException("Tool is not owned by role");
            }
            Object stepPeriodDays = step.input().get("periodDays");
            if (stepPeriodDays != null && !Integer.valueOf(periodDays).equals(stepPeriodDays)) {
                throw new IllegalArgumentException("step periodDays must match plan periodDays");
            }
        }
    }

    public static List<String> fixedToolNamesFor(RoleAgentAnalysisType analysisType) {
        Objects.requireNonNull(analysisType, "analysisType");
        return analysisType.fixedToolNames();
    }

    /** Returns the canonical role owner for a concrete Tool or legacy fact alias. */
    public static RoleAgentType ownerOf(String toolName) {
        return RoleAgentAnalysisType.ownerOf(toolName);
    }

    private static boolean isOrderedNonEmptySubsequence(
            List<String> fixedToolNames,
            List<String> actualToolNames) {
        if (actualToolNames.isEmpty() || actualToolNames.size() > fixedToolNames.size()) {
            return false;
        }
        int fixedIndex = 0;
        for (String actualToolName : actualToolNames) {
            while (fixedIndex < fixedToolNames.size()
                    && !fixedToolNames.get(fixedIndex).equals(actualToolName)) {
                fixedIndex++;
            }
            if (fixedIndex == fixedToolNames.size()) {
                return false;
            }
            fixedIndex++;
        }
        return true;
    }

    public List<String> toolNames() {
        return steps.stream().map(RoleAgentStep::toolName).toList();
    }
}
