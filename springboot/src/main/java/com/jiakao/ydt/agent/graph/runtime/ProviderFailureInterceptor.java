package com.jiakao.ydt.agent.graph.runtime;

import com.alibaba.cloud.ai.graph.agent.interceptor.ModelCallHandler;
import com.alibaba.cloud.ai.graph.agent.interceptor.ModelInterceptor;
import com.alibaba.cloud.ai.graph.agent.interceptor.ModelRequest;
import com.alibaba.cloud.ai.graph.agent.interceptor.ModelResponse;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import org.springframework.ai.chat.messages.AssistantMessage;

import java.util.Objects;

/**
 * 把 RC2 {@code AgentLlmNode} <strong>吞掉的 provider 失败</strong>重新变成异常。
 *
 * <p>框架两处 {@code catch (Exception e)} 都会返回
 * {@code ModelResponse.of(new AssistantMessage("Exception: " + e.getMessage()))}
 * （{@code AgentLlmNode.java:213-215} 流式、{@code :247-249} 非流式），而
 * {@code ReactAgent.call} 走的是非流式分支（{@code Agent.java:255-278}，
 * {@code _stream_=false} 在 {@code :275}），因此异常永远不会到达专家节点动作。</p>
 *
 * <p><b>判定为什么是严格的</b>：只有同时满足
 * <ol>
 *   <li>{@code response.getChatResponse() == null}——真实 provider 回复一定带着
 *       {@code ChatResponse}（{@code ModelResponse.of(message, response)}），被吞掉的失败走的是
 *       {@code ModelResponse.of(message)} 这个没有 provider 元数据的重载；</li>
 *   <li>消息文本以框架固定的哨兵前缀 {@code "Exception: "} 开头</li>
 * </ol>
 * 才判定为吞掉的失败。因此一条<em>合法</em>的、恰好以 {@code "Exception: "} 开头的交付物
 * （例如最终作者真的要写一段以该词开头的排障说明）仍然可以正常交付——它必然带有 provider 的
 * {@code ChatResponse}。</p>
 *
 * <p><b>插桩位置</b>：{@code interceptModel} 是在 {@code AgentLlmNode} 的 try/catch
 * <em>之外</em>被调用的（{@code chainedHandler.call(modelRequest)}），所以这里抛出会直接让模型节点失败，
 * 从而让专家节点动作、图运行与 {@code AgentGraphRegistry.run} 一起失败，而不是把
 * {@code "Exception: …"} 写进 output key。</p>
 *
 * <p><b>残余风险</b>：如果框架未来改成在哨兵消息上补一个 {@code ChatResponse}，这个判定就会失效
 * （失败会再次被当成成功）。缓解措施是 {@code LlmParticipationTest} 的两个 provider 失败用例——
 * 它们直接断言运行必须失败、且轨迹里不出现 {@code "Exception: "}，因此框架行为一变就会变红。</p>
 */
public final class ProviderFailureInterceptor extends ModelInterceptor {

    /** 框架 {@code AgentLlmNode} 在 catch 分支里写死的前缀。 */
    static final String SWALLOWED_PREFIX = "Exception: ";

    /** 诊断片段的最大字符数（先脱敏再截断）。 */
    private static final int EXCERPT_CHARS = 200;

    private final String agentName;

    public ProviderFailureInterceptor(String agentName) {
        this.agentName = Objects.requireNonNull(agentName, "agentName");
    }

    @Override
    public String getName() {
        return "provider-failure-guard:" + agentName;
    }

    @Override
    public ModelResponse interceptModel(ModelRequest request, ModelCallHandler handler) {
        ModelResponse response = handler.call(request);
        if (isSwallowedProviderFailure(response)) {
            throw new AgentProviderFailureException(agentName, excerpt(response));
        }
        return response;
    }

    /**
     * 是否是框架吞掉的 provider 失败：<strong>没有 provider 元数据</strong>且文本以哨兵前缀开头。
     */
    static boolean isSwallowedProviderFailure(ModelResponse response) {
        if (response == null || response.getChatResponse() != null) {
            return false;
        }
        if (!(response.getMessage() instanceof AssistantMessage message)) {
            return false;
        }
        String text = message.getText();
        return text != null && text.startsWith(SWALLOWED_PREFIX);
    }

    /** 先按敏感数据策略脱敏，再截断；绝不返回未脱敏原文。 */
    private static String excerpt(ModelResponse response) {
        if (!(response.getMessage() instanceof AssistantMessage message) || message.getText() == null) {
            return "";
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(message.getText())
                .replaceAll("\\s+", " ")
                .trim();
        return redacted.length() <= EXCERPT_CHARS ? redacted : redacted.substring(0, EXCERPT_CHARS);
    }
}
