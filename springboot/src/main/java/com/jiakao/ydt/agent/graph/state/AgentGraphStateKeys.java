package com.jiakao.ydt.agent.graph.state;

/**
 * 图状态键的唯一常量来源；字符串与设计 §6.2 的状态表逐字对应。
 *
 * <p>合并策略由 {@link AgentGraphStateFactory} 统一登记：{@code messages}/{@code decisions}/
 * {@code trajectory_events} 只追加、永不覆盖，其余键（含每个专家 output key）走 REPLACE。</p>
 */
public final class AgentGraphStateKeys {

    /** 全图共享消息总线（Append）。 */
    public static final String MESSAGES = "messages";

    /** 原始任务文本（Replace）。 */
    public static final String INPUT = "input";

    /** 当前 Supervisor 轮次（Replace）。 */
    public static final String TURN = "turn";

    /**
     * 预拼好的专家输出摘要 String（Replace）。
     *
     * <p><b>必须是 String，不能是 List</b>：框架的
     * {@code AgentLlmNode.renderTemplatedUserMessage()} 会跳过 {@code messages} 键与所有
     * {@code List} 值，用 List 注入会让占位符静默渲染为空。</p>
     */
    public static final String KNOWN_OUTPUTS = "known_outputs";

    /** 历史路由决策数组（Append）。 */
    public static final String DECISIONS = "decisions";

    /** 已触发的护栏名称（Replace）。 */
    public static final String GUARDRAIL_TRIPPED = "guardrail_tripped";

    /** 剩余预算与触发原因（Replace）。 */
    public static final String GUARDRAIL_STATE = "guardrail_state";

    /** final author 锁（Replace）。 */
    public static final String FINAL_AUTHOR_LOCKED = "final_author_locked";

    /** 当前图唯一 final output key（Replace）。 */
    public static final String FINAL_AUTHOR_KEY = "final_author_key";

    /** 运行模型调用计数（Replace）。 */
    public static final String LLM_CALL_COUNT = "llm_call_count";

    /** 运行总 token 计数（Replace）。 */
    public static final String TOTAL_TOKENS = "total_tokens";

    /** 运行内轨迹事件（Append）。 */
    public static final String TRAJECTORY_EVENTS = "trajectory_events";

    private AgentGraphStateKeys() {
    }
}
