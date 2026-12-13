package com.jiakao.ydt.dto.aihistory;

import com.fasterxml.jackson.databind.JsonNode;
import com.jiakao.ydt.agent.contract.AdminDiagnosticView;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 一次 Agent 运行的历史详情（设计 §8.4）。
 *
 * <p>尾部三个组件是 M4 的加性扩展：{@code graphId}（服务端选定的图 ID）、
 * {@code orchestration}（图运行摘要，来源于 {@link AgentOrchestration}）与 {@code trajectory}
 * （脱敏后的图轨迹事件）。三者对旧历史行都是空态：{@code graphId}/{@code orchestration} 为
 * {@code null}，{@code trajectory} 为空列表，因此读取旧记录<strong>不会</strong>抛错。</p>
 *
 * <p><b>构造器兼容</b>：本记录曾依次是 14 组件（合并基线）、15 组件（Task 10 加 {@code delivery}）
 * 与 18 组件。前两个旧签名都作为委托构造器保留：旧调用点继续编译，且行为与新增字段之前完全一致
 * （{@code delivery} 默认空串、新字段默认空态）。</p>
 *
 * @param id            运行 ID
 * @param agentType     入口标识（例如 {@code STUDENT_DRIVING}）；本设计不新增 {@code analysis_type}
 * @param title         运行标题
 * @param status        {@code RUNNING}/{@code SUCCEEDED}/{@code DEGRADED}/{@code FAILED}
 * @param degraded      是否以显式降级收场
 * @param request       脱敏后的请求摘要
 * @param result        结果载荷（含 {@code delivery} 与图摘要，若本次运行有的话）
 * @param toolTrace     旧工具摘要（兼容字段）
 * @param summary       运行摘要
 * @param errorType     稳定失败域代码
 * @param errorMessage  受控失败文案
 * @param startedAt     开始时间
 * @param completedAt   结束时间
 * @param durationMs    耗时毫秒
 * @param delivery      完整交付物（唯一权威来源；旧历史行为空串）
 * @param graphId       图 ID；旧历史行为 {@code null}
 * @param orchestration 图编排摘要；旧历史行或失败行为 {@code null}
 * @param trajectory    脱敏轨迹事件；旧历史行或没有轨迹时为空列表
 */
public record AiAgentRunDetail(
        Long id,
        String agentType,
        String title,
        String status,
        boolean degraded,
        JsonNode request,
        JsonNode result,
        List<AiAgentToolTrace> toolTrace,
        String summary,
        String errorType,
        String errorMessage,
        LocalDateTime startedAt,
        LocalDateTime completedAt,
        long durationMs,
        String delivery,
        String graphId,
        AgentOrchestration orchestration,
        List<AgentTrajectoryEvent> trajectory,
        String modelName,
        AiAgentRunModelAudit modelAudit,
        AdminDiagnosticView adminDiagnostics) {

    /**
     * Compatibility constructor for the pre-Stage-6 20-component signature (adminDiagnostics defaults to null).
     */
    public AiAgentRunDetail(
            Long id,
            String agentType,
            String title,
            String status,
            boolean degraded,
            JsonNode request,
            JsonNode result,
            List<AiAgentToolTrace> toolTrace,
            String summary,
            String errorType,
            String errorMessage,
            LocalDateTime startedAt,
            LocalDateTime completedAt,
            long durationMs,
            String delivery,
            String graphId,
            AgentOrchestration orchestration,
            List<AgentTrajectoryEvent> trajectory,
            String modelName,
            AiAgentRunModelAudit modelAudit) {
        this(id, agentType, title, status, degraded, request, result, toolTrace, summary,
                errorType, errorMessage, startedAt, completedAt, durationMs, delivery, graphId,
                orchestration, trajectory, modelName, modelAudit, null);
    }

    /**
     * Compatibility constructor for the pre-model-pinning 18-component signature.
     */
    public AiAgentRunDetail(
            Long id,
            String agentType,
            String title,
            String status,
            boolean degraded,
            JsonNode request,
            JsonNode result,
            List<AiAgentToolTrace> toolTrace,
            String summary,
            String errorType,
            String errorMessage,
            LocalDateTime startedAt,
            LocalDateTime completedAt,
            long durationMs,
            String delivery,
            String graphId,
            AgentOrchestration orchestration,
            List<AgentTrajectoryEvent> trajectory) {
        this(id, agentType, title, status, degraded, request, result, toolTrace, summary,
                errorType, errorMessage, startedAt, completedAt, durationMs, delivery, graphId,
                orchestration, trajectory, null, null);
    }

    /**
     * Compatibility constructor for the pre-delivery 14-component signature: history callers and
     * tests written against it keep compiling and behaving (delivery defaults to an empty string,
     * which the compatibility empty-state of old history records already relies on, and every
     * graph field defaults to its empty state).
     */
    public AiAgentRunDetail(
            Long id,
            String agentType,
            String title,
            String status,
            boolean degraded,
            JsonNode request,
            JsonNode result,
            List<AiAgentToolTrace> toolTrace,
            String summary,
            String errorType,
            String errorMessage,
            LocalDateTime startedAt,
            LocalDateTime completedAt,
            long durationMs) {
        this(id, agentType, title, status, degraded, request, result, toolTrace, summary,
                errorType, errorMessage, startedAt, completedAt, durationMs, "", null, null, List.of());
    }

    /**
     * Compatibility constructor for the delivery-only 15-component signature (Task 10): the three
     * graph components are additions and default to their empty state.
     */
    public AiAgentRunDetail(
            Long id,
            String agentType,
            String title,
            String status,
            boolean degraded,
            JsonNode request,
            JsonNode result,
            List<AiAgentToolTrace> toolTrace,
            String summary,
            String errorType,
            String errorMessage,
            LocalDateTime startedAt,
            LocalDateTime completedAt,
            long durationMs,
            String delivery) {
        this(id, agentType, title, status, degraded, request, result, toolTrace, summary,
                errorType, errorMessage, startedAt, completedAt, durationMs, delivery, null, null,
                List.of());
    }

    public AiAgentRunDetail {
        delivery = delivery == null ? "" : delivery;
        trajectory = List.copyOf(trajectory == null ? List.of() : trajectory);
    }
}
