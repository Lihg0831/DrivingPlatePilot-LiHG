package com.jiakao.ydt.agent.graph.model;

import java.util.Objects;

/**
 * 一次模型调用的轨迹归属：谁在什么图、什么角色、以哪种事件类型发起。
 *
 * <p>{@code TracedChatModel} 用它把“这次调用算 route 还是 model 还是 finalize”变得显式，
 * 而不是靠线程上下文猜测（框架的节点动作不保证线程亲和）。</p>
 *
 * <p><b>护栏也在这里（fix round 2，从 out-of-scope 提升）</b>：{@code guardrail} 是本次运行的
 * 护栏执行器。它必须随<em>调用</em>传递，不能放在 {@code TracedChatModel} 的字段上——
 * 那个 Bean 是单例/共享的，而 Task 15 会引入 4 worker 的异步执行器，两个并发
 * {@code registry.run} 会互相覆盖彼此的护栏（一个运行触发上限后，另一个运行也会被判成降级）。
 * scope 由每个运行自己的节点动作闭包构造，因此挂在 scope 上天然是 per-run 的。</p>
 *
 * @param graphId   图 ID
 * @param roleCode  角色码
 * @param agent     发起调用的节点名
 * @param event     轨迹事件类型（{@code route}/{@code model}/{@code finalize}）
 * @param recorder  本次运行的轨迹权威来源
 * @param guardrail 本次运行的护栏执行器；{@code null} 表示不做护栏强制（纯记账/单测调用）
 */
public record AgentModelCallScope(
        String graphId,
        String roleCode,
        String agent,
        String event,
        AgentTrajectoryRecorder recorder,
        com.jiakao.ydt.agent.graph.runtime.AgentGraphGuardrail guardrail,
        String modelNameOverride) {

    public AgentModelCallScope {
        Objects.requireNonNull(graphId, "graphId");
        Objects.requireNonNull(roleCode, "roleCode");
        Objects.requireNonNull(agent, "agent");
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(recorder, "recorder");
        modelNameOverride = (modelNameOverride == null || modelNameOverride.isBlank())
                ? null : modelNameOverride.trim();
    }

    /** 兼容 6 参构造器：不覆盖模型名，使用本次运行锁定的高质量模型。 */
    public AgentModelCallScope(String graphId, String roleCode, String agent, String event,
                               AgentTrajectoryRecorder recorder,
                               com.jiakao.ydt.agent.graph.runtime.AgentGraphGuardrail guardrail) {
        this(graphId, roleCode, agent, event, recorder, guardrail, null);
    }

    /**
     * 不带护栏的归属（纯记账/单测调用）；行为与 Task 8 之前一致。
     */
    public AgentModelCallScope(String graphId, String roleCode, String agent, String event,
                               AgentTrajectoryRecorder recorder) {
        this(graphId, roleCode, agent, event, recorder, null, null);
    }

    /** SPEC-04 FR-04-08：同供应商内节点级模型名覆写（仅用于路由分层，绝不切换供应商）。 */
    public AgentModelCallScope withModelNameOverride(String override) {
        return new AgentModelCallScope(graphId, roleCode, agent, event, recorder, guardrail, override);
    }
}
