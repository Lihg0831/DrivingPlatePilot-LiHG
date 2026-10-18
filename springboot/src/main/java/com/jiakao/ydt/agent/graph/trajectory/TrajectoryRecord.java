package com.jiakao.ydt.agent.graph.trajectory;

import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;

import java.util.List;
import java.util.Objects;

/**
 * 交给持久化缝的一次运行轨迹。
 *
 * <p>它是 {@code AgentTrajectoryRecorder}（运行内类型权威）与各 sink（运行行 / JSONL）之间的
 * <strong>信封</strong>：只有已经脱敏的事件 + 行上下文，没有任何原文、prompt 或工具参数。</p>
 *
 * <p><b>runId 为什么在信封上也在每个事件上</b>（§11.2 裁定）：信封上的 {@code runId} 让 sink
 * 不必依赖行上下文就能写出可追溯的记录；事件上的 {@code runId} 让"只搬运事件数组"的消费者
 * （{@code trajectory_json}、批量导出的 {@code events}）同样不丢行上下文。两者都是同一个
 * 服务端 ID，不构成第二份真相。</p>
 *
 * @param runId     运行记录 ID；{@code 0} 表示没有运行行（嵌入式/单测），绝不是真实 ID
 * @param graphId   图 ID
 * @param roleCode  角色码
 * @param agentType 运行记录使用的 agentType
 * @param status    终态字面量（{@code SUCCEEDED}/{@code DEGRADED}/{@code FAILED}）；未知时为空串
 * @param degraded  终态是否显式降级（与 {@code AgentOrchestration.degraded} 同语义）
 * @param events    已脱敏的有序事件（{@code seq} 连续）
 */
public record TrajectoryRecord(
        long runId,
        String graphId,
        String roleCode,
        String agentType,
        String status,
        boolean degraded,
        List<AgentTrajectoryEvent> events) {

    public TrajectoryRecord {
        Objects.requireNonNull(graphId, "graphId");
        Objects.requireNonNull(roleCode, "roleCode");
        if (runId < 0) {
            throw new IllegalArgumentException("runId 不能为负: " + runId);
        }
        agentType = agentType == null ? "" : agentType;
        status = status == null ? "" : status;
        events = List.copyOf(events == null ? List.of() : events);
    }
}
