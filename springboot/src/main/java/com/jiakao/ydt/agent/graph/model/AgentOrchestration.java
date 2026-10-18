package com.jiakao.ydt.agent.graph.model;

import java.util.Objects;

/**
 * 一次图运行的编排摘要。
 *
 * <p>字段分两组：</p>
 * <ul>
 *   <li><b>M1 形态</b>：图身份、轮次、模型调用计数、token 与 final author；</li>
 *   <li><b>Task 9 的降级合同</b>（设计 §12.2）：{@code guardrailTripped} 是<em>护栏名</em>
 *       （{@code maxRounds}/{@code maxLlmCalls}/{@code maxTotalTokens}/{@code maxDeadline}，
 *       未触发时为空串——<strong>不是布尔</strong>，因为“哪一条限制了本次运行”必须能被读出），
 *       {@code degraded} 表示本次运行是否以显式降级收场，{@code degradedReason} 是脱敏后的
 *       一句原因。</li>
 * </ul>
 *
 * <p><b>token 口径</b>：{@code promptTokens}/{@code completionTokens}/{@code totalTokens}
 * 由 {@code AgentGraphRegistry} 从轨迹收集器汇总，同时包含标了 {@code provider} 与标了
 * {@code estimate} 的事件——护栏读的就是同一个数（见 {@code AgentGraphGuardrail#totalTokens()}），
 * 因此“结果里报的数”与“护栏判定的数”永远一致，且绝不会是那个无写入者的状态键。</p>
 *
 * @param graphId          图 ID
 * @param roleCode         角色码
 * @param turns            已经越过的 Supervisor 轮次数
 * @param llmCallCount     已经发起的模型调用次数（含 Supervisor 内的非法路由重试）
 * @param promptTokens     运行内 prompt token 合计
 * @param completionTokens 运行内 completion token 合计
 * @param totalTokens      两者之和，外加 {@code estimate} 口径的估算 token
 * @param finalAuthor      本图唯一 final author 的节点名
 * @param guardrailTripped 已触发的护栏名（空串表示未触发）
 * @param degraded         本次运行是否以显式降级收场
 * @param degradedReason   降级原因（脱敏；未降级时为空串）
 */
public record AgentOrchestration(
        String graphId,
        String roleCode,
        int turns,
        int llmCallCount,
        long promptTokens,
        long completionTokens,
        long totalTokens,
        String finalAuthor,
        String guardrailTripped,
        boolean degraded,
        String degradedReason) {

    public AgentOrchestration {
        Objects.requireNonNull(graphId, "graphId");
        Objects.requireNonNull(roleCode, "roleCode");
        finalAuthor = finalAuthor == null ? "" : finalAuthor;
        guardrailTripped = guardrailTripped == null ? "" : guardrailTripped;
        degradedReason = degradedReason == null ? "" : degradedReason;
    }
}
