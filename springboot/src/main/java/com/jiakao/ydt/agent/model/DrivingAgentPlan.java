package com.jiakao.ydt.agent.model;

import lombok.Getter;

import java.util.List;

/**
 * Typed and bounded plan produced before any student data Tool is executed.
 */
@Getter
public class DrivingAgentPlan {

    private final Integer subject;
    private final String reason;
    private final List<DrivingAgentStep> steps;
    private final int replanningRound;

    public DrivingAgentPlan(Integer subject, String reason, List<DrivingAgentStep> steps) {
        this(subject, reason, steps, 0);
    }

    public DrivingAgentPlan(Integer subject, String reason, List<DrivingAgentStep> steps, int replanningRound) {
        this.subject = subject;
        this.reason = reason;
        this.steps = List.copyOf(steps == null ? List.of() : steps);
        this.replanningRound = replanningRound;
    }
}
