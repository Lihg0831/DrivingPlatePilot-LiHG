package com.jiakao.ydt.agent.graph.trajectory;

import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 批量导出里的一次运行（设计 §11.4 的"每个运行一行 JSON"的输入）。
 *
 * <p>它只承载<strong>服务端已产生的产物</strong>：终态 {@link AgentGraphResult}（状态、交付物、
 * 编排摘要）+ 权威 recorder 的事件序列 + 服务端请求摘要。因此导出不会重新执行图、不会重新推导
 * 决策，也不会产生第二份真相。</p>
 *
 * <p><b>为什么带 {@code runId} 与 {@code scenario}</b>：批量导出行会离开运行行，只有它自己的
 * 行上下文能说明这是哪一次运行、哪个场景（§11.2 的 {@code runId} 裁定）。</p>
 *
 * @param runId     运行记录 ID
 * @param graphId   图 ID
 * @param roleCode  角色码
 * @param agentType 运行记录的 agentType
 * @param scenario  批量场景名（单次导出时为调用方给出的标签）
 * @param request   服务端请求摘要（键集合与运行记录一致）
 * @param result    终态结果（交付物与编排摘要的唯一来源）
 * @param events    权威 recorder 的脱敏事件（有序，{@code seq} 连续）
 */
public record TrajectoryExportRun(
        long runId,
        String graphId,
        String roleCode,
        String agentType,
        String scenario,
        Map<String, Object> request,
        AgentGraphResult result,
        List<AgentTrajectoryEvent> events) {

    public TrajectoryExportRun {
        Objects.requireNonNull(graphId, "graphId");
        Objects.requireNonNull(roleCode, "roleCode");
        Objects.requireNonNull(result, "result");
        scenario = scenario == null ? "" : scenario;
        agentType = agentType == null ? "" : agentType;
        request = Collections.unmodifiableMap(new LinkedHashMap<>(
                request == null ? Map.of() : request));
        events = List.copyOf(events == null ? List.of() : events);
    }

    /**
     * 从生产执行结果构造。
     *
     * <p>轨迹取 {@link AgentGraphExecutionService.Execution#recorder()} 而不是
     * {@code graphResult().trajectory()}：降级出口会在结果装配之后补记带 {@code degraded} 的
     * {@code finalize} 事件，recorder 因此是终态的权威（与运行记录落库的取值一致）。</p>
     */
    public static TrajectoryExportRun of(AgentGraphExecutionService.Execution execution,
                                         String scenario, Map<String, Object> request) {
        Objects.requireNonNull(execution, "execution");
        AgentGraphResult result = execution.graphResult();
        return new TrajectoryExportRun(
                execution.runId(),
                result.graphId(),
                result.orchestration().roleCode(),
                execution.agentType(),
                scenario,
                request,
                result,
                execution.recorder().events());
    }

    /** 编排摘要（含 {@code guardrailTripped}/{@code degradedReason}：它们不可从事件推导）。 */
    public AgentOrchestration orchestration() {
        return result.orchestration();
    }

    /** 终态字面量（{@code completed}/{@code incomplete}/{@code DEGRADED}）。 */
    public String status() {
        return result.status();
    }

    /** 终态是否显式降级。 */
    public boolean degraded() {
        return result.degraded();
    }

    /** 交付物原文（再次脱敏，幂等；交付物是服务端最终文本，不做截断）。 */
    public String delivery() {
        return RoleAgentSensitiveDataPolicy.redactModelText(result.delivery());
    }

    /** 交付物的 SHA-256：先脱敏再 hash，与事件同一条纪律。 */
    public String deliveryHash() {
        return AgentTrajectoryRecorder.hashOf(delivery());
    }

    /** 路由决策序列（按事件顺序，跳过空决策）；正常完成的运行以 {@code FINISH} 结尾。 */
    public List<String> decisions() {
        List<String> decisions = new ArrayList<>();
        for (AgentTrajectoryEvent event : events) {
            if (AgentTrajectoryEvent.ROUTE.equals(event.event()) && !event.decision().isBlank()) {
                decisions.add(event.decision());
            }
        }
        return List.copyOf(decisions);
    }

    /** 消息摘要：每次真实模型调用（route/model）的脱敏摘要，按顺序。 */
    public List<String> messages() {
        List<String> messages = new ArrayList<>();
        for (AgentTrajectoryEvent event : events) {
            boolean modelCall = AgentTrajectoryEvent.ROUTE.equals(event.event())
                    || AgentTrajectoryEvent.MODEL.equals(event.event());
            if (modelCall && !event.summary().isBlank()) {
                messages.add(event.summary());
            }
        }
        return List.copyOf(messages);
    }

    /**
     * 每个 output key 的<strong>脱敏摘要</strong>（后写的覆盖先写的）。
     *
     * <p>这里刻意只放摘要而不是完整模型输出：批量导出行是离线证据，不是交付物本体；
     * 交付物本体在 {@link #delivery()}（{@code final_output}）里。</p>
     */
    public Map<String, String> outputs() {
        Map<String, String> outputs = new LinkedHashMap<>();
        for (AgentTrajectoryEvent event : events) {
            if (!event.outputKey().isBlank() && !event.summary().isBlank()) {
                outputs.put(event.outputKey(), event.summary());
            }
        }
        return Collections.unmodifiableMap(outputs);
    }
}
