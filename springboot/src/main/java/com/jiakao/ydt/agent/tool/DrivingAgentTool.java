package com.jiakao.ydt.agent.tool;

/**
 * In-process, read-only Tool contract for the driving advice Agent.
 */
public interface DrivingAgentTool {

    String name();

    Object execute(DrivingAgentToolContext context);
}
