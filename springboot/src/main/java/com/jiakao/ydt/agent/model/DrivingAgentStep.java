package com.jiakao.ydt.agent.model;

import lombok.Getter;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One bounded, auditable step in the driving advice workflow.
 */
@Getter
public class DrivingAgentStep {

    public enum Status {
        PLANNED,
        RUNNING,
        SUCCEEDED,
        FAILED,
        SKIPPED
    }

    private final String tool;
    private final Map<String, Object> input;
    private Status status = Status.PLANNED;
    private Object output;
    private String error;

    public DrivingAgentStep(String tool, Map<String, Object> input) {
        this.tool = tool;
        this.input = Map.copyOf(new LinkedHashMap<>(input == null ? Map.of() : input));
    }

    public void markRunning() {
        status = Status.RUNNING;
    }

    public void markSucceeded(Object output) {
        status = Status.SUCCEEDED;
        this.output = output;
        this.error = null;
    }

    public void markFailed(String error) {
        status = Status.FAILED;
        this.error = error;
        this.output = null;
    }

    public void markSkipped(String reason) {
        status = Status.SKIPPED;
        this.error = reason;
        this.output = null;
    }
}
