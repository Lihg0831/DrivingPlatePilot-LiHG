package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentCompatibilityFormatter;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 入口层单测的共享夹具（Task 11）：当被测对象只是"构造服务端请求 + 透传结果"的薄适配器时，
 * 用一个已完成运行的 {@link AgentGraphExecutionService.Execution} 代替整条图链路。
 *
 * <p>它不是生产代码，也不放宽任何断言：图链路的真实行为由
 * {@code AgentGraphExecutionServiceTest} / {@code NoLegacyOrchestrationOnDegradeTest}
 * 用生产 YAML + stub provider 覆盖。</p>
 */
public final class GraphExecutionFixtures {

    private GraphExecutionFixtures() {
    }

    /** 一次已完成的学生运行（交付物与 DTO 均由调用方给出）。 */
    public static AgentGraphExecutionService.Execution studentExecution(long runId,
                                                                       DrivingAgentResponse response) {
        AgentGraphResult result = completed("student_driving_graph", "STUDENT");
        return new AgentGraphExecutionService.Execution(
                runId, result.graphId(), "STUDENT_DRIVING", result, assembly(result),
                new AgentTrajectoryRecorder(result.graphId(), "STUDENT"),
                new RoleAgentFactBundle(RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                        List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                        LocalDateTime.of(2026, 9, 10, 9, 0)),
                response, null);
    }

    /** 一次已完成的角色运行。 */
    public static AgentGraphExecutionService.Execution roleExecution(long runId,
                                                                    String graphId, String roleCode,
                                                                    String agentType,
                                                                    RoleAgentAnalysisResponse response) {
        AgentGraphResult result = completed(graphId, roleCode);
        return new AgentGraphExecutionService.Execution(
                runId, graphId, agentType, result, assembly(result),
                new AgentTrajectoryRecorder(graphId, roleCode),
                new RoleAgentFactBundle(RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                        List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                        LocalDateTime.of(2026, 9, 10, 9, 0)),
                null, response);
    }

    /** 一次 completed 的图结果（空轨迹、空交付物由调用方在装配后覆盖）。 */
    public static AgentGraphResult completed(String graphId, String roleCode) {
        return new AgentGraphResult(
                graphId,
                AgentGraphResult.STATUS_COMPLETED,
                "占位交付物",
                new AgentOrchestration(graphId, roleCode, 1, 2, 0L, 0L, 0L,
                        "final_author", "", false, ""),
                List.of());
    }

    /** 未降级的装配结果。 */
    public static AgentGraphResultAssembler.Assembly assembly(AgentGraphResult result) {
        return new AgentGraphResultAssembler.Assembly(
                result, AgentCompatibilityFormatter.Narrative.empty(), false, "");
    }
}
