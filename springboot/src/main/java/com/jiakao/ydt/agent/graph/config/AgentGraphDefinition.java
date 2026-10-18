package com.jiakao.ydt.agent.graph.config;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 强类型图合同，逐字对应 {@code classpath:agent-graphs.yml}。
 *
 * <p>YAML 有意混用两种命名：图级键（{@code graphId}/{@code roleCode}/{@code agentType}）与
 * guardrails（{@code maxRounds}/{@code maxLlmCalls}/{@code maxTotalTokens}）是 camelCase，
 * 而角色卡与 supervisor 块沿用提示词合同的 snake_case。因此这里**不走全局
 * {@code PropertyNamingStrategies.SNAKE_CASE}**（那会把 {@code graphId} 误绑成 {@code graph_id}），
 * 只对 snake_case 的组件显式标注 {@link JsonProperty}。</p>
 *
 * <p>{@code is_final_author} 是基本类型 {@code boolean}：绑定层必须让缺失该键或使用
 * camelCase {@code isFinalAuthor} 的配置直接失败，绝不允许静默落成 {@code false}
 * （见 {@link AgentGraphConfigurationLoader}）。</p>
 */
public record AgentGraphDefinition(
        String graphId,
        String roleCode,
        String agentType,
        Supervisor supervisor,
        List<Expert> experts,
        Guardrails guardrails) {

    public record Supervisor(String name,
                             @JsonProperty("system_prompt") String systemPrompt,
                             String instruction,
                             @JsonProperty("allowed_targets") List<String> allowedTargets) {
    }

    public record Expert(String name,
                         String description,
                         @JsonProperty("system_prompt") String systemPrompt,
                         @JsonProperty("output_key") String outputKey,
                         List<String> tools,
                         @JsonProperty("is_final_author") boolean finalAuthor) {
    }

    /**
     * 每图的护栏三元组 + final author 专属预留。
     *
     * <p>{@code finalAuthorReserveMillis} 是 <strong>record 组件</strong>，因此它在严格绑定下是
     * <em>必需</em>键：{@code AgentGraphConfigurationLoader} 开着
     * {@code FAIL_ON_MISSING_CREATOR_PROPERTIES}（这是该类"坏配置必须建图期失败"的核心保证），
     * 所以"可选组件"在这里做不到——试过的两种写法都被它拒绝：
     * record 里放 {@code Long} 可选组件、以及改成带无参构造器的 class，Jackson 都仍把它当 creator
     * 属性判成 missing。于是选择"每个 guardrails 块都显式写"，让绑定期而不是运行期发现遗漏。</p>
     *
     * <p><b>取值（2026-09-18 实测）</b>：生产四张图 30000ms；测试脚手架按各自预算写小值
     * （脚手架预算常只有几秒，预留 ≥ 预算时 {@code AgentGraphBuilder} 会按"没有预留"处理）。
     * 30 秒的依据：作者的模型调用实测需要 8~14 秒来写完一份报告（run 89 授出 8 秒、失败；
     * run 90 授出 14.2 秒、被 provider 卡死吃光），取 30 秒留出抖动余量。</p>
     *
     * <p><strong>它没有 {@code application.yml} 的对应项</strong>，这是有意的：那三行
     * {@code ai.agent.graph.max-*} 已经因为"绑定了却没人读"误导过一次（见 README
     * 「三条护栏在哪配」），不再新增第二个配了不生效的地方。</p>
     */
    public record Guardrails(int maxRounds, int maxLlmCalls, long maxTotalTokens,
                             long finalAuthorReserveMillis) {

        /** 三元组重载：不配预留（等价于没有预留，供嵌入式装配与单测使用）。 */
        public Guardrails(int maxRounds, int maxLlmCalls, long maxTotalTokens) {
            this(maxRounds, maxLlmCalls, maxTotalTokens, 0L);
        }

        /** 生效的预留毫秒数。 */
        public long finalAuthorReserve() {
            return finalAuthorReserveMillis;
        }
    }
}
