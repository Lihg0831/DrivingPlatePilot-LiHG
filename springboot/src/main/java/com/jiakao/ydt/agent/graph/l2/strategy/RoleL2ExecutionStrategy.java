package com.jiakao.ydt.agent.graph.l2.strategy;

import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.l2.L2GraphExecutionPipeline;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Role strategy SPI for L2 graph execution (COACH / SCHOOL / ADMIN).
 */
public interface RoleL2ExecutionStrategy {

    boolean supports(RoleAgentType agentType);

    L2GraphExecutionPipeline.L2Outcome execute(RoleExecutionContext context);

    record RoleExecutionContext(
            long runId,
            AgentScope roleScope,
            RoleAgentAnalysisType analysisType,
            AgentGraphRequest request,
            AgentGraphDefinition definition,
            RoleAgentToolRegistry roleToolRegistry,
            RoleAgentFactCollector fallbackFactCollector,
            TracedChatModel runModel,
            AgentTrajectoryRecorder recorder,
            long deadlineNanos,
            LocalDateTime factCutoffAt,
            String contractVersion,
            List<String> sharedWritingContract) {
    }
}
