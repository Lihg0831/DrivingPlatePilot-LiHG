package com.jiakao.ydt.agent.graph.state;

import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.KeyStrategyFactory;
import com.alibaba.cloud.ai.graph.KeyStrategyFactoryBuilder;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 状态合并策略与初始状态的唯一构造点（设计 §6.2 / I3）。
 *
 * <p>策略表固定为：默认 REPLACE；{@code messages}/{@code decisions}/{@code trajectory_events}
 * 走 APPEND；每个专家的 output key 显式登记 REPLACE。框架在
 * {@code OverAllState.updateState} 里对未登记的键回落到 REPLACE，因此这里显式登记
 * output key 只是把合同写死，行为与回落一致。</p>
 */
public final class AgentGraphStateFactory {

    /** 只追加、永不覆盖的状态键。 */
    private static final List<String> APPEND_KEYS = List.of(
            AgentGraphStateKeys.MESSAGES,
            AgentGraphStateKeys.DECISIONS,
            AgentGraphStateKeys.TRAJECTORY_EVENTS);

    private AgentGraphStateFactory() {
    }

    /**
     * @param outputKeys 当前图全部专家的 output key
     * @return 可交给 {@code new StateGraph(name, factory)} 的策略工厂
     */
    public static KeyStrategyFactory keyStrategies(Collection<String> outputKeys) {
        Objects.requireNonNull(outputKeys, "outputKeys");
        KeyStrategyFactoryBuilder builder = KeyStrategy.builder().defaultStrategy(KeyStrategy.REPLACE);
        APPEND_KEYS.forEach(key -> builder.addStrategy(key, KeyStrategy.APPEND));
        outputKeys.forEach(key -> builder.addStrategy(requireKey(key), KeyStrategy.REPLACE));
        return builder.build();
    }

    /**
     * M1 初始状态：入图前 {@code turn=0}、无已锁定 final author、三项预算计数归零、
     * 三个 append 通道为空集合；{@code known_outputs} 是空 String 而不是空 List。
     *
     * <p><b>计数器类型说明</b>：{@code total_tokens} 在这里是 {@link Integer} 而不是
     * {@code Long}。框架生成 {@code NodeOutput} 时用
     * {@code SpringAIJacksonStateSerializer} 克隆状态，而该 mapper 对静态类型为
     * {@code Object} 的值开启了 {@code DefaultTyping.NON_FINAL}：装箱 {@code Long} 会被写成
     * {@code ["java.lang.Long",0]} 这样的类型包装数组，读回时框架自带的
     * {@code GenericMapDeserializer} 不会展开它，于是状态里的 {@code Long} 会退化成
     * {@code ArrayList}；{@code Integer}/{@code String}/{@code Boolean} 不受影响。
     * 因此运行内整数计数器统一用 {@link Integer}，在 API 边界（
     * {@code AgentOrchestration} 的 {@code long} 字段）再放宽。</p>
     *
     * @param input           规范化后的任务文本
     * @param finalAuthorKey  当前图唯一 final output key
     */
    public static Map<String, Object> initialState(String input, String finalAuthorKey) {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(finalAuthorKey, "finalAuthorKey");
        Map<String, Object> state = new LinkedHashMap<>();
        state.put(AgentGraphStateKeys.INPUT, input);
        state.put(AgentGraphStateKeys.TURN, 0);
        state.put(AgentGraphStateKeys.KNOWN_OUTPUTS, "");
        state.put(AgentGraphStateKeys.FINAL_AUTHOR_LOCKED, false);
        state.put(AgentGraphStateKeys.FINAL_AUTHOR_KEY, finalAuthorKey);
        state.put(AgentGraphStateKeys.GUARDRAIL_TRIPPED, "");
        state.put(AgentGraphStateKeys.GUARDRAIL_STATE, "");
        state.put(AgentGraphStateKeys.LLM_CALL_COUNT, 0);
        state.put(AgentGraphStateKeys.TOTAL_TOKENS, 0);
        state.put(AgentGraphStateKeys.MESSAGES, List.of());
        state.put(AgentGraphStateKeys.DECISIONS, List.of());
        state.put(AgentGraphStateKeys.TRAJECTORY_EVENTS, List.of());
        return Map.copyOf(state);
    }

    private static String requireKey(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("专家 output key 不能为空");
        }
        return key;
    }
}
