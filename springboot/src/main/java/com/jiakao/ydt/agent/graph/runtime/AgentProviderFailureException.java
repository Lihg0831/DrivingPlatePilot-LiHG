package com.jiakao.ydt.agent.graph.runtime;

import java.util.Objects;

/**
 * 专家（含最终作者）的模型调用<strong>真实失败</strong>：RC2 的 {@code AgentLlmNode} 把 provider
 * 异常吞成了一条 {@code AssistantMessage("Exception: " + msg)}，本异常由
 * {@link ProviderFailureInterceptor} 在吞掉之后、写状态之前抛出。
 *
 * <p>为什么必须有这个类型：如果不把它变成异常，被吞掉的失败会以字符串形式进入
 * <ul>
 *   <li>专家的 output key；</li>
 *   <li>后续每个专家与 Supervisor 看到的 {@code known_outputs}；</li>
 *   <li>final author 的最终 output key（随后立即上锁），</li>
 * </ul>
 * 于是 {@code AgentGraphRegistry} 会以 {@code STATUS_COMPLETED} 返回一段
 * {@code "Exception: …"} 作为交付物——把故障报成成功。设计 §12.2 与 Task 9 的降级路径都要求
 * 这类失败<strong>可被检测</strong>，因此这里给出一个可被上层 catch 的确定类型。</p>
 *
 * <p>信息最小化：只带专家名与经 {@code RoleAgentSensitiveDataPolicy} 脱敏、截断后的诊断片段，
 * 绝不携带原始 prompt、用户输入或完整模型输出。</p>
 */
public class AgentProviderFailureException extends RuntimeException {

    private final String agent;
    private final String providerExcerpt;

    public AgentProviderFailureException(String agent, String providerExcerpt) {
        super("专家节点 " + agent + " 的模型调用失败（provider 异常被框架吞成 AssistantMessage）: "
                + (providerExcerpt == null || providerExcerpt.isBlank() ? "<empty>" : providerExcerpt));
        this.agent = Objects.requireNonNull(agent, "agent");
        this.providerExcerpt = providerExcerpt == null ? "" : providerExcerpt;
    }

    /** 发生失败的专家/最终作者名（用于降级文案与轨迹归属）。 */
    public String agent() {
        return agent;
    }

    /** 已脱敏、已截断的 provider 诊断片段；绝不含原始 prompt 或完整输出。 */
    public String providerExcerpt() {
        return providerExcerpt;
    }
}
