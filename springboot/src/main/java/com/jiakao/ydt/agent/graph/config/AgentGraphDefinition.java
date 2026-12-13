package com.jiakao.ydt.agent.graph.config;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Objects;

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
                         @JsonProperty("is_final_author") boolean finalAuthor,
                         @JsonProperty("execution_group") String executionGroup,
                         @JsonProperty("depends_on") List<String> dependsOn) {

        public static final String GROUP_FACTS = "facts";
        public static final String GROUP_ENRICHMENT = "enrichment";
        public static final String GROUP_SYNTHESIS = "synthesis";

        public Expert {
            if (dependsOn == null) {
                dependsOn = List.of();
            } else if (dependsOn.stream().noneMatch(Objects::isNull)) {
                dependsOn = List.copyOf(dependsOn);
            }
        }

        /** 向后兼容的 6 参构造器（旧图未配置 execution_group / depends_on）。 */
        public Expert(String name,
                      String description,
                      String systemPrompt,
                      String outputKey,
                      List<String> tools,
                      boolean finalAuthor) {
            this(name, description, systemPrompt, outputKey, tools, finalAuthor, null, List.of());
        }

        /**
         * 有效执行阶段组：省略时非最终作者默认为 {@code "facts"}，最终作者默认为 {@code "synthesis"}。
         */
        public String effectiveExecutionGroup() {
            if (executionGroup != null && !executionGroup.isBlank()) {
                return executionGroup.trim();
            }
            return finalAuthor ? GROUP_SYNTHESIS : GROUP_FACTS;
        }

        /** 有效前置依赖列表（永不为 null）。 */
        public List<String> effectiveDependsOn() {
            return dependsOn == null ? List.of() : dependsOn;
        }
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
    public record Guardrails(
            int maxRounds,
            int maxLlmCalls,
            long maxTotalTokens,
            Long finalAuthorReserveMillis,
            Double finalAuthorReserveRatio,
            Long finalAuthorReserveMinMillis,
            Long finalAuthorReserveMaxMillis,
            Integer maxExpertToolRounds) {

        public static final int DEFAULT_MAX_EXPERT_TOOL_ROUNDS = 5;
        public static final long DEFAULT_FINAL_AUTHOR_RESERVE_MIN_MILLIS = 5_000L;
        public static final long DEFAULT_FINAL_AUTHOR_RESERVE_MAX_MILLIS = 30_000L;

        /** 三元组重载：不配预留（等价于没有预留，供嵌入式装配与单测使用）。 */
        public Guardrails(int maxRounds, int maxLlmCalls, long maxTotalTokens) {
            this(maxRounds, maxLlmCalls, maxTotalTokens, 0L, null, null, null, null);
        }

        /** 四元组兼容重载：旧的绝对预留毫秒值。 */
        public Guardrails(int maxRounds, int maxLlmCalls, long maxTotalTokens, long finalAuthorReserveMillis) {
            this(maxRounds, maxLlmCalls, maxTotalTokens, finalAuthorReserveMillis, null, null, null, null);
        }

        /** 是否仅配置了旧的绝对 finalAuthorReserveMillis（未配置比例制）。 */
        public boolean usesLegacyReserve() {
            return (finalAuthorReserveRatio == null || finalAuthorReserveRatio <= 0.0)
                    && finalAuthorReserveMillis != null
                    && finalAuthorReserveMillis > 0L;
        }

        /** 兼容旧调用点：返回配置的绝对值（未配置时为 0）。 */
        public long finalAuthorReserve() {
            return finalAuthorReserveMillis == null ? 0L : finalAuthorReserveMillis;
        }

        /**
         * SPEC-02A FR-2A-05 / §8.2：按运行预算计算有效 final author 预留毫秒数。
         */
        public long effectiveFinalAuthorReserveMillis(long budgetMillis) {
            if (budgetMillis <= 0L) {
                return 0L;
            }
            if (finalAuthorReserveRatio != null && finalAuthorReserveRatio > 0.0) {
                long raw = Math.round(budgetMillis * finalAuthorReserveRatio);
                long min = finalAuthorReserveMinMillis != null && finalAuthorReserveMinMillis > 0L
                        ? finalAuthorReserveMinMillis : DEFAULT_FINAL_AUTHOR_RESERVE_MIN_MILLIS;
                long max = finalAuthorReserveMaxMillis != null && finalAuthorReserveMaxMillis > 0L
                        ? finalAuthorReserveMaxMillis : DEFAULT_FINAL_AUTHOR_RESERVE_MAX_MILLIS;
                long clamped = Math.max(min, Math.min(max, raw));
                if (clamped >= budgetMillis) {
                    return Math.max(1_000L, budgetMillis / 4L);
                }
                return clamped;
            }
            if (finalAuthorReserveMillis != null && finalAuthorReserveMillis > 0L) {
                long capped = Math.min(finalAuthorReserveMillis, budgetMillis / 2L);
                if (capped <= 0L || capped >= budgetMillis) {
                    return 0L;
                }
                return capped;
            }
            return 0L;
        }

        /** SPEC-02A FR-2A-06 / §9：单专家 ReAct 工具调用轮次上限。 */
        public int effectiveMaxExpertToolRounds() {
            return maxExpertToolRounds != null && maxExpertToolRounds > 0
                    ? maxExpertToolRounds : DEFAULT_MAX_EXPERT_TOOL_ROUNDS;
        }
    }
}
