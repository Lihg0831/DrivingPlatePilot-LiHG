package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphBuilder;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphGuardrail;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphResultAssembler;
import com.jiakao.ydt.agent.graph.runtime.AgentProviderFailureException;
import com.jiakao.ydt.agent.graph.runtime.GraphRoutingException;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateFactory;
import com.jiakao.ydt.agent.graph.state.AgentGraphStateKeys;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.OverAllState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 9 的三护栏出口合同（设计 §12.1 / §12.2）。
 *
 * <p><b>被证明的行为</b>：每一次护栏触发都以<em>正常返回</em>的
 * {@link AgentGraphResult} 结束——不是抛错、不是 500——且结果里同时具备：</p>
 * <ol>
 *   <li>{@code status} 恰为 {@link AgentGraphResult#STATUS_DEGRADED}；</li>
 *   <li>{@code delivery} 非空，并写明是哪一条护栏结束了本次运行（显式 {@code [降级]} 标注）；</li>
 *   <li>{@code orchestration.guardrailTripped()} 是该护栏的<strong>名字</strong>
 *       （{@code maxRounds}/{@code maxLlmCalls}/{@code maxTotalTokens}），不是布尔；</li>
 *   <li>{@code orchestration.degraded()} 为真，且 {@code degradedReason()} 非空；</li>
 *   <li>轨迹里有一条 {@code guardrail} 事件，最后一条是 {@code finalize}；</li>
 *   <li>触发之后 <strong>不再有任何模型调用</strong>：护栏的第一件事是停住图，
 *       而不是让 provider 再多跑一轮。</li>
 * </ol>
 *
 * <p><b>三条护栏的检查位置</b>（同一份 {@code AgentGraphGuardrail} 契约）：</p>
 * <ul>
 *   <li>{@code turn >= maxRounds}：Supervisor 节点<em>入口</em>、推进轮次之前；</li>
 *   <li>{@code llmCallCount >= maxLlmCalls}：每一次 <em>route/model/tool 调用之前</em>
 *       （含 Supervisor 单次进入内的非法路由重试，见 {@code countIllegalRoutingRetries}）；</li>
 *   <li>{@code totalTokens >= maxTotalTokens}：同一批检查点，读的是 recorder 的
 *       provider + estimate 合计（绝不读一个恒为 0 的状态键）。</li>
 * </ul>
 */
class GuardrailTest {

    /**
     * 每条护栏一个最小触发场景。三条都跑在同一份生产装载路径上，只换 guardrails 数值。
     *
     * @param key                     期望出现在 {@code guardrailTripped()} 里的护栏名
     * @param maxRounds               {@code guardrails.maxRounds}
     * @param maxLlmCalls             {@code guardrails.maxLlmCalls}
     * @param maxTotalTokens          {@code guardrails.maxTotalTokens}
     * @param expectedCallsBeforeTrip 触发前应当已经发生的模型调用次数
     *                                （{@code -1} 表示该场景不做调用次数断言）
     */
    static Stream<Arguments> guardrailCases() {
        return Stream.of(
                // 第一轮：路由到 final author（1 次 route 调用）并交付（1 次专家调用）。
                // 第二轮入口：turn(1) >= maxRounds(1) → 在第二次路由调用之前停住。
                Arguments.of("maxRounds", 1, 8, 60000L, 2),
                // maxLlmCalls=1：第一次路由调用后计数到 1，第二次路由调用之前停住。
                Arguments.of("maxLlmCalls", 1, 1, 60000L, 1),
                // maxTotalTokens=5：第一次路由调用的估算 token（prompt + 输出）已远超 5，
                // 因此第二次路由调用之前停住。
                Arguments.of("maxTotalTokens", 1, 8, 5L, 1));
    }

    /**
     * 每条护栏触发原因里必须读得到的中文说法。
     *
     * <p><b>用户 2026-09-20：内部配置键不得出现在用户可见文案里</b>，因此原因模板改成
     * 纯中文口语说法（「模型调用已达上限（上限 45 次）」而不是「（maxLlmCalls=45）」）。
     * 「能读出为什么提前结束」这条既有断言因此改为认这些中文词，而不是认配置键本身。</p>
     */
    private static String expectedReasonWord(String key) {
        return switch (key) {
            case AgentGraphGuardrail.MAX_ROUNDS -> "轮次上限";
            case AgentGraphGuardrail.MAX_LLM_CALLS -> "模型调用已达上限";
            case AgentGraphGuardrail.MAX_TOTAL_TOKENS -> "token 总量已达上限";
            default -> "运行预算不足";
        };
    }

    /**
     * <strong>用户 2026-09-20：护栏原因与降级通知文案里不得出现内部配置键。</strong>
     *
     * <p>实测证据（Task 4 自己的 RED 输出）：
     * {@code [降级]本次运行提前结束（maxLlmCalls）：模型调用已达上限（maxLlmCalls=14）；以下为降级输出。}
     * ——交付物是全页最显眼的文本，却带着内部配置键。前端字典只能映射
     * {@code orchestration.guardrailTripped} 这个<em>字段值</em>，改不到内嵌在自由文本里的同一批标识符，
     * 因此必须在<strong>服务端模板</strong>这一层修。</p>
     *
     * <p>本用例覆盖两条路径，都走生产装载路径的真实运行：</p>
     * <ol>
     *   <li>{@code AgentGraphGuardrail} 的 trip 原因 → 进入 {@code degradedReason()}；</li>
     *   <li>降级通知文案 → 进入交付物（轮次护栏走 finalize 的
     *       {@code delivery()/postDeliveryNotice()}；调用/token 护栏在图内抛出后走
     *       {@code AgentGraphRegistry.explicitDegradeDelivery} 的交付物前缀）。</li>
     * </ol>
     */
    @ParameterizedTest(name = "{0} 的原因与降级文案不得出现内部配置键")
    @MethodSource("guardrailCases")
    void guardrailReasonsAndNoticesNeverLeakTheInternalConfigKeys(String key, int maxRounds,
                                                                  int maxLlmCalls, long maxTotalTokens,
                                                                  int expectedCallsBeforeTrip) {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"FINISH\"}")
                .expert(authorText());
        AgentGraphRegistry registry = DegradeTestHarness.registry(
                maxRounds, maxLlmCalls, maxTotalTokens, model);

        AgentGraphResult result = registry.run(DegradeTestHarness.GRAPH_ID,
                DegradeTestHarness.student(42L), "验证护栏文案不含内部配置键");

        String reason = result.orchestration().degradedReason();
        String delivery = result.delivery();
        assertThat(reason).isNotBlank();
        assertThat(delivery).isNotBlank();
        for (String configKey : List.of(AgentGraphGuardrail.MAX_ROUNDS, AgentGraphGuardrail.MAX_LLM_CALLS,
                AgentGraphGuardrail.MAX_TOTAL_TOKENS, AgentGraphGuardrail.MAX_DEADLINE)) {
            assertThat(reason)
                    .as("降级原因不得出现内部配置键 %s（原因=%s）", configKey, reason)
                    .doesNotContain(configKey);
            assertThat(delivery)
                    .as("降级交付物不得出现内部配置键 %s（交付物=%s）", configKey, delivery)
                    .doesNotContain(configKey);
        }
        // guardrailTripped 本身仍是契约值：只有展示层（前端字典）负责把它换成中文。
        assertThat(result.orchestration().guardrailTripped()).isEqualTo(key);
    }

    /**
     * 两条静态通知模板也把护栏名拼进中文句子，必须同样走中文说法
     * （{@link AgentGraphGuardrail#postDeliveryNotice(String)} 的调用方传的就是护栏名）。
     */
    @Test
    void theStaticNoticeTemplatesLocaliseTheGuardrailName() {
        for (String key : List.of(AgentGraphGuardrail.MAX_ROUNDS, AgentGraphGuardrail.MAX_LLM_CALLS,
                AgentGraphGuardrail.MAX_TOTAL_TOKENS, AgentGraphGuardrail.MAX_DEADLINE)) {
            assertThat(AgentGraphGuardrail.postDeliveryNotice(key))
                    .as("投递后通知不得出现内部配置键 %s", key)
                    .contains(AgentGraphGuardrail.displayName(key))
                    .doesNotContain(key);
        }
    }

    /**
     * <strong>用户 2026-09-20（R29）：{@code guardrailTripped} / 降级 {@code kind} 的闭集必须逐个有中文名。</strong>
     *
     * <p>闭集<strong>从代码枚举</strong>，不是照抄任何清单：三条 YAML 护栏（{@link AgentGraphGuardrail#KEYS}）
     * 与预算出口（{@code maxDeadline}）、{@code AgentGraphRegistry.classify} 真正返回的三个出口
     * （{@code provider}/{@code routing}/{@code unknown}，这里直接调用分类器拿值）、
     * 以及结果装配层的 {@code DELIVERY_FACT_CONSTRAINT}/{@code FORMATTER_FAILURE}。</p>
     *
     * <p>断言跨语言：服务端分类值必须在<strong>前端字典文件</strong>里有条目
     * ——否则页面「护栏」一行会再次直出英文。读文件的做法沿用
     * {@code PlaceholderGraphAcceptanceTest} 读 README 的同一约定（相对仓库根解析）。</p>
     *
     * <p>唯一无法枚举的形态是异常类名（{@code classify} 的兜底分支把 {@code getSimpleName()}
     * 当作 kind，那是被逐字锁定的契约值）：它**不由这份枚举覆盖**，而由 R33 的"按构造落中文"
     * 规则兜住 —— 服务端 {@code displayName} 与前端 {@code formatGuardrailKind} 对任何未命中的
     * 分类值都给出同一个说法「未识别的运行失败」（见下面的专项用例）。
     * <b>展示层此前那条"按形状匹配异常类名"的规则已删除</b>：枚举永远追不上 classify 的兜底分支
     * （它可能返回 {@code Exception} / {@code Error} / {@code Throwable} 这些裸 JDK 名）。</p>
     */
    @Test
    void everyGuardrailTrippedClassificationHasAChineseLabelInTheFrontendDictionary() throws Exception {
        // 会经过服务端 displayName(...) 的那一半：三条 YAML 护栏 + 预算出口 + classify 的三个出口。
        List<String> serverRendered = new java.util.ArrayList<>(AgentGraphGuardrail.KEYS);
        serverRendered.add(AgentGraphGuardrail.MAX_DEADLINE);
        serverRendered.add(AgentGraphRegistry.classifyForResult(
                new AgentProviderFailureException("t9_author", "provider exploded")));
        serverRendered.add(AgentGraphRegistry.classifyForResult(
                new GraphRoutingException("no legal target")));
        serverRendered.add(AgentGraphRegistry.classifyForResult(new RuntimeException() {
        }));  // 匿名类没有 simple name → classify 的兜底出口 "unknown"
        // 只由前端「护栏」一行渲染的两个 kind（交付物侧的降级文案由装配器自己出中文）。
        List<String> frontendOnly = List.of(
                AgentGraphResultAssembler.DELIVERY_FACT_CONSTRAINT,
                AgentGraphResultAssembler.FORMATTER_FAILURE);

        String frontendLabels = frontendLabelMaps();
        for (String value : serverRendered) {
            assertThat(AgentGraphGuardrail.displayName(value))
                    .as("服务端显示层必须给分类值 %s 一个中文说法", value)
                    .isNotEqualTo(value);
        }
        for (String value : java.util.stream.Stream.concat(
                serverRendered.stream(), frontendOnly.stream()).toList()) {
            assertThat(frontendLabels)
                    .as("前端字典必须覆盖分类值 %s，否则「护栏」一行会再次直出英文", value)
                    .contains(value + ":");
        }
        // 未识别的分类值（含裸 JDK 名与将来新增的分支）由下面的专项用例按"构造"性质断言，
        // 这里只钉住"已知闭集"这一半（它仍然有价值：具名说法必须准确）。
        assertThat(AgentGraphGuardrail.displayName("IllegalStateException"))
                .isEqualTo("未识别的运行失败");
        assertThat(frontendLabels)
                .as("前端必须同样给出通用的中文说法")
                .contains("未识别的运行失败");
    }

    /**
     * <strong>用户 2026-09-20（R33）：未识别的分类值必须"按构造"落中文，而不是靠枚举。</strong>
     *
     * <p>枚举式的覆盖守卫有两个洞：{@code AgentGraphRegistry.classify} 将来新增一个分支时，
     * 任何"我知道的出口"清单都不会包含它；而按<b>形状</b>匹配的规则又漏掉了
     * {@code AgentGraphRegistry.classify} 的兜底分支确实可能返回的裸 JDK 名
     * （{@code failureType} 取的是 {@code getSimpleName()}，{@code Exception} / {@code Error} /
     * {@code Throwable} 本身就会原样返回）。</p>
     *
     * <p>因此契约改成一句与集合无关的话：<b>字典命中 → 具名中文；其余一律 → 通用中文说法</b>。
     * 本用例只断言这条性质本身（不列举任何"已知出口"），所以新增分类天然被覆盖。</p>
     */
    @Test
    void anyUnrecognisedKindRendersChineseByConstruction() {
        for (String kind : List.of("WeirdNewKind", "budget", "Exception", "Error", "Throwable",
                "IllegalStateException", "OutOfMemoryError", "some_future_kind")) {
            assertThat(AgentGraphGuardrail.displayName(kind))
                    .as("分类值 %s 不得原样直出", kind)
                    .isEqualTo("未识别的运行失败");
            // 用户可见的那处通知也必须看不出原值。
            assertThat(AgentGraphGuardrail.postDeliveryNotice(kind))
                    .as("投递后通知不得出现分类值 %s", kind)
                    .doesNotContain(kind);
        }
        assertThat(AgentGraphGuardrail.displayName("")).isEmpty();
        assertThat(AgentGraphGuardrail.displayName(null)).isEmpty();
        // 契约值本身没被改：分类值仍原样可从 guardrailTripped 读到。
        assertThat(AgentGraphRegistry.classifyForResult(new IllegalStateException("boom")))
                .isEqualTo("IllegalStateException");
    }

    /** 前端字典文件（位于仓库的 {@code vue/}，不是 {@code springboot} 的测试资源）。 */
    private static String frontendLabelMaps() throws java.io.IOException {
        java.nio.file.Path direct = java.nio.file.Path.of(
                "..", "vue", "src", "utils", "labelMaps.js");
        java.nio.file.Path fromRoot = java.nio.file.Path.of("vue", "src", "utils", "labelMaps.js");
        java.nio.file.Path resolved =
                java.nio.file.Files.exists(direct) ? direct : fromRoot;
        assertThat(java.nio.file.Files.exists(resolved))
                .as("前端字典必须存在: %s", resolved.toAbsolutePath())
                .isTrue();
        return java.nio.file.Files.readString(resolved, java.nio.charset.StandardCharsets.UTF_8);
    }

    @ParameterizedTest(name = "{0} 触发后仍以非空降级结果收场")
    @MethodSource("guardrailCases")
    void everyGuardrailReturnsNonEmptyDegraded(String key, int maxRounds, int maxLlmCalls,
                                               long maxTotalTokens, int expectedCallsBeforeTrip) {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"FINISH\"}")
                .expert("占位交付物：仅用于验证编排。");
        AgentGraphRegistry registry = DegradeTestHarness.registry(
                maxRounds, maxLlmCalls, maxTotalTokens, model);

        AgentGraphResult result = registry.run(DegradeTestHarness.GRAPH_ID,
                DegradeTestHarness.student(42L), "验证三护栏");

        assertThat(result.status())
                .as("护栏出口是显式的 DEGRADED，不是异常、不是 incomplete")
                .isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(result.delivery())
                .as("降级交付物非空（作者已产出的真实交付物会保留，绝不返回空白）")
                .isNotBlank();
        if (expectedCallsBeforeTrip <= 1) {
            // 触发时作者还没运行：交付物必须是显式降级文案。
            assertThat(result.delivery())
                    .as("作者未运行时交付物是显式标注的降级文本")
                    .contains(AgentGraphResult.DEGRADE_LABEL);
        }
        assertThat(result.orchestration().guardrailTripped()).isEqualTo(key);
        assertThat(result.orchestration().degraded()).isTrue();
        assertThat(result.orchestration().degradedReason())
                .as("降级原因非空：结果里必须能读出为什么提前结束")
                .isNotBlank()
                .contains(expectedReasonWord(key))
                // 用户 2026-09-20：内部配置键不得出现在用户可见文案里（护栏名本身仍是契约值）。
                .doesNotContain(key);
        assertThat(result.orchestration().turns())
                .as("轮次停在护栏触发的那一轮，不越界推进")
                .isBetween(1, maxRounds);
        assertThat(result.orchestration().llmCallCount())
                .as("护栏是硬上限：计数不得超过 maxLlmCalls")
                .isLessThanOrEqualTo(maxLlmCalls);
        assertThat(result.orchestration().totalTokens())
                .as("护栏读的是真实总数（provider + estimate），绝不读一个恒为 0 的键")
                .isGreaterThan(0L);

        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::event)
                .as("轨迹必须留下一条 guardrail 事件，并以 finalize 收尾")
                .contains(AgentTrajectoryEvent.GUARDRAIL)
                .endsWith(AgentTrajectoryEvent.FINALIZE);
        AgentTrajectoryEvent guardrail = result.trajectory().stream()
                .filter(event -> AgentTrajectoryEvent.GUARDRAIL.equals(event.event()))
                .findFirst()
                .orElseThrow();
        assertThat(guardrail.decision())
                .as("guardrail 事件的 decision 就是触发原因")
                .contains(expectedReasonWord(key))
                // 用户 2026-09-20：轨迹里的原因同样不得出现内部配置键（轨迹会渲染到页面）。
                .doesNotContain(key);
        assertThat(guardrail.usageSource())
                .as("护栏事件不调用模型，因此没有 token 来源")
                .isEmpty();

        assertThat(model.calls())
                .as("触发点之后不得再有任何模型调用：%s", key)
                .isEqualTo(expectedCallsBeforeTrip);
    }

    /**
     * 护栏名 + 原因必须真的写进<strong>图状态通道</strong>，而不是只在结果对象上凑出来。
     *
     * <p>读法只有一条可靠路径：走生产装载路径跑一次，再从结果对象上与状态同源的字段回读。
     * {@code guardrail_tripped} 的名字与 {@code guardrail_state} 的原因都由
     * {@code AgentGraphGuardrail} 写入，后者是 {@code GraphExpertFactory} 渲染
     * {@code {previous_feedback}} 的唯一来源。</p>
     */
    @Test
    void aTrippedGuardrailNamesItselfAndCarriesAReasonForTheExpertFeedbackLine() {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"FINISH\"}")
                .expert("占位交付物：仅用于验证编排。");
        AgentGraphRegistry registry = DegradeTestHarness.registry(10, 1, 60000L, model);

        AgentGraphResult result = registry.run(DegradeTestHarness.GRAPH_ID,
                DegradeTestHarness.student(42L), "验证护栏状态通道");

        assertThat(result.orchestration().guardrailTripped()).isEqualTo("maxLlmCalls");
        assertThat(result.orchestration().degradedReason())
                // 用户 2026-09-20：内部配置键不得出现在用户可见文案里（护栏名本身仍是契约值）。
                .contains(expectedReasonWord("maxLlmCalls"))
                .doesNotContain("maxLlmCalls");
        assertThat(AgentGraphStateKeys.GUARDRAIL_TRIPPED).isEqualTo("guardrail_tripped");
        assertThat(AgentGraphStateKeys.GUARDRAIL_STATE).isEqualTo("guardrail_state");
    }

    /**
     * ② 的读数面：护栏的 token 口径必须包含<strong>估算</strong> token。
     *
     * <p>stub provider 从不返回 provider usage，因此 {@code providerPromptTokens()} 恒为 0；
     * 若护栏只读 provider 合计，它就会永远比较 {@code 0 >= 5} 而永不触发，
     * 这条护栏就退化成一句空话。</p>
     */
    @Test
    void theTokenGuardrailCountsEstimatedTokensWhenProviderUsageIsAbsent() {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"FINISH\"}")
                .expert("占位交付物：仅用于验证编排。");
        AgentGraphRegistry registry = DegradeTestHarness.registry(8, 8, 5L, model);

        AgentGraphResult result = registry.run(DegradeTestHarness.GRAPH_ID,
                DegradeTestHarness.student(42L), "验证 token 护栏口径");

        assertThat(result.orchestration().promptTokens())
                .as("stub 没有 provider usage：provider 口径确实是 0")
                .isZero();
        assertThat(result.orchestration().totalTokens())
                .as("总数必须把估算 token 算进来，否则护栏读到的永远是 0")
                .isGreaterThan(0L);
        assertThat(result.orchestration().guardrailTripped()).isEqualTo("maxTotalTokens");
    }

    /**
     * ③ 的收尾面：护栏触发后，{@code finalize} 只读 {@code final_author_key}；
     * 交付物没有产出（作者从未运行）时也必须给出非空、带原因的降级文本，
     * 而且**绝不用护栏文案覆盖作者真实产出的交付物**。
     */
    @Test
    void aTripBeforeTheAuthorEverRanStillProducesANonEmptyLabelledDelivery() {
        // maxLlmCalls=1：第一次路由调用后计数到 1，第二次路由调用之前就被拦下，
        // 因此 final author 一次都没有运行过。
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"FINISH\"}")
                .expert("占位交付物：仅用于验证编排。");
        AgentGraphRegistry registry = DegradeTestHarness.registry(8, 1, 60000L, model);

        AgentGraphResult result = registry.run(DegradeTestHarness.GRAPH_ID,
                DegradeTestHarness.student(42L), "验证作者未运行时的降级文本");

        assertThat(result.delivery())
                .as("作者一次都没跑：交付物必须明确说明这是降级文本，而不是空白")
                .isNotBlank()
                .contains("[降级]");
        assertThat(result.orchestration().finalAuthor()).isEqualTo("t9_author");
        assertThat(result.orchestration().degraded()).isTrue();
        assertThat(result.orchestration().guardrailTripped()).isEqualTo("maxLlmCalls");
    }

    /**
     * 反向保证：护栏在 final author <strong>已经产出之后</strong>才触发时，
     * 交付物仍是作者写下的真实文本，且<strong>前面加上带标注的降级通知</strong>，
     * 说明是哪条护栏提前结束了运行（设计 §12.2：交付物必须“写明是哪条限制结束了运行”）。
     *
     * <p>两半都要成立：<em>不顶掉</em>真实交付物 + <em>不</em>把原因留给读者去猜。</p>
     */
    @Test
    void aTripAfterTheAuthorProducedKeepsTheRealDeliveryUnderALabelledNotice() {
        // maxRounds=1：第一轮正常跑完（route → t9_author 交付），第二轮入口才被轮次护栏拦下。
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"FINISH\"}")
                .expert(authorText());
        AgentGraphRegistry registry = DegradeTestHarness.registry(1, 8, 60000L, model);

        AgentGraphResult result = registry.run(DegradeTestHarness.GRAPH_ID,
                DegradeTestHarness.student(42L), "验证交付物不被护栏文案顶掉");

        assertThat(result.orchestration().guardrailTripped()).isEqualTo("maxRounds");
        assertThat(result.status())
                .as("§12.2 裁定：护栏一旦触发就是 DEGRADED，即使交付物看起来是完整的")
                .isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(result.orchestration().degraded()).isTrue();
        assertThat(result.delivery())
                .as("作者已经产出的真实交付物必须原样保留")
                .contains(authorText());
        assertThat(result.delivery())
                .as("降级通知必须带显式标注并点名触发的护栏")
                .startsWith(AgentGraphResult.DEGRADE_LABEL)
                // 用户 2026-09-20：内部配置键不得出现在用户可见文案里（通知里说中文护栏名）。
                .contains(AgentGraphGuardrail.displayName("maxRounds"))
                .doesNotContain("maxRounds");
        assertThat(result.delivery())
                .as("通知在前、作者原文在后：绝不替换已产出的文本")
                .startsWith(AgentGraphResult.DEGRADE_LABEL
                        + AgentGraphGuardrail.postDeliveryNotice("maxRounds"));
        assertThat(result.delivery().lines().count())
                .as("通知与原文之间必须分行，原文保持完整可读")
                .isGreaterThan(1L);
        assertThat(result.delivery())
                .as("原文一字不改地出现在通知之后")
                .endsWith(authorText());
    }

    /** 作者真实产出的占位文本（测试里只此一份，避免两处字面量漂移）。 */
    private static String authorText() {
        return "占位交付物：仅用于验证编排。";
    }

    // ------------------------------------------------------------------
    // Important 1 / 2 / 3：状态与 guardrailTripped 的完整性
    // ------------------------------------------------------------------

    /**
     * <strong>Important 1</strong>：无法识别的崩溃也必须是显式降级。
     *
     * <p>旧实现的兜底分支返回空的类型串，于是结果变成 {@code status=completed} /
     * {@code degraded=false}——一次崩溃被报成成功运行，直接违反 §12.2。这里对着归类器本身
     * 逐字锁定：任何输入都不得产出空的失败类型。</p>
     */
    @Test
    void anUnrecognisedAbortStillClassifiesAsANonEmptyDegradedKind() {
        assertThat(AgentGraphRegistry.classifyForResult(new IllegalStateException("boom")))
                .as("兜底归类必须给出非空类型，否则装配层会把崩溃报成 completed")
                .isNotBlank();
        assertThat(AgentGraphRegistry.classifyForResult(new IllegalStateException("boom")))
                .isEqualTo("IllegalStateException");
        assertThat(AgentGraphRegistry.classifyForResult(
                new com.jiakao.ydt.agent.graph.runtime.GraphRoutingException("no legal target")))
                .as("已知类型仍然归到自己的名字")
                .isEqualTo("routing");
        assertThat(AgentGraphRegistry.classifyForResult(
                new com.jiakao.ydt.agent.graph.runtime.AgentProviderFailureException("t9_author", "x")))
                .isEqualTo("provider");
    }

    /**
     * <strong>2026-09-18 线上根因（runs 89/94/95/97/98）</strong>：Supervisor 在
     * <strong>final author 一次都没跑过</strong>的时候说 {@code FINISH}，路由层必须把它改道到作者，
     * 而不是直接收尾。
     *
     * <p>实测形状（school 图 run 98，120 秒异步道、17 次调用、22.8 秒）：专家跑完后 Supervisor 在
     * 那一轮末尾决定 {@code FINISH} → finalize 读到空的 {@code final_author_key} → 写下
     * "未产出交付物"兜底文案并记 {@code deliveryMissing}；<strong>紧接着</strong>（轨迹 seq 22）
     * 框架才真的调用作者，作者花了 6.4 秒产出了带 3 条 priorities 的完整 JSON——但那份产出已经
     * 没有任何地方接收。于是交付物永远是 135 字的兜底文案，页面上的"优先级项"永远是空数组。</p>
     *
     * <p>本测试锁定改道：作者必须真的被派发、它的产出必须成为交付物。</p>
     */
    @Test
    void finishingBeforeTheFinalAuthorEverRanIsRedirectedToTheAuthor() {
        // 唯一一条路由决策就是 FINISH——作者从来没被派发过。作者跑完之后 Supervisor 会再被问一次，
        // 因此第二条决策仍是 FINISH（这次才真的收尾）。
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"FINISH\"}", "{\"agent\":\"FINISH\"}")
                .expert("## 驾校运营健康报告\n\n结论：教练负载不均是当前首要问题。");
        AgentGraphRegistry registry = DegradeTestHarness.registry(8, 8, 60000L, model);

        AgentGraphResult result = registry.run(DegradeTestHarness.GRAPH_ID,
                DegradeTestHarness.student(42L), "验证 FINISH 改道");

        assertThat(result.delivery())
                .as("作者必须被改道调用，它的产出必须成为交付物（而不是兜底文案）")
                .contains("驾校运营健康报告")
                .doesNotContain(AgentGraphResult.DEGRADE_LABEL);
        assertThat(result.deliveredUsableContent())
                .as("作者产出过 = 这次运行有可用交付物")
                .isTrue();
        assertThat(model.expertCalls())
                .as("作者必须真的被调用一次")
                .isEqualTo(1);
    }

    /**
     * <strong>Important 2</strong>：图正常跑完但没有任何交付物 → {@code incomplete}，不是
     * {@code completed}。
     *
     * <p>交付物文本会被替换成最小兜底文案（非空），因此状态判定不能再看“文本是否为空”——
     * 必须由“作者是否产出过”决定。</p>
     */
    @Test
    void aRunThatProducedNoDeliveryIsIncompleteNotCompleted() {
        // 第一轮路由直接 FINISH（改道后作者会被派发），但作者返回空串 → 仍然没有交付物。
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"FINISH\"}", "{\"agent\":\"FINISH\"}")
                .expert("");
        AgentGraphRegistry registry = DegradeTestHarness.registry(8, 8, 60000L, model);

        AgentGraphResult result = registry.run(DegradeTestHarness.GRAPH_ID,
                DegradeTestHarness.student(42L), "验证无交付物时的状态");

        assertThat(result.status())
                .as("没有交付物的运行不是 completed")
                .isEqualTo(AgentGraphResult.STATUS_INCOMPLETE);
        assertThat(result.orchestration().degraded())
                .as("它也不是降级：没有护栏触发、没有归类失败")
                .isFalse();
        assertThat(result.orchestration().guardrailTripped()).isEmpty();
        assertThat(result.delivery())
                .as("交付物仍然非空，但它是显式的最小兜底文案")
                .isNotBlank()
                .contains(AgentGraphResult.DEGRADE_LABEL);
    }

    /**
     * <strong>2026-09-18 回归（线上 run 89 的假阳性）</strong>：final author <em>被派发过</em>但返回了
     * 空字符串时，运行必须记成 {@code incomplete}，绝不能因为兜底文案非空而报 {@code completed}。
     *
     * <p>缺陷位置：{@code AgentGraphBuilder} 的 finalize 节点在 {@code delivery.isBlank()} 分支里
     * 先 {@code noteDeliveryMissing()}，随后<strong>无条件</strong> {@code noteDelivered(delivery)}
     * ——而 {@code noteDelivered} 会把 {@code deliveryMissing} 清回 false。于是
     * {@code AgentGraphRegistry.assemble} 读到的是"作者产出过"，状态被报成 {@code completed}。
     * 线上 run 89 就是这样以 {@code status=SUCCEEDED / degraded=0} 落库，交付物却是
     * "[降级] 本次运行未产出交付物"，把一次真实失败伪装成成功。</p>
     */
    @Test
    void anAuthorThatReturnsBlankOutputIsIncompleteNotCompleted() {
        // 路由到作者、作者空回复、之后 FINISH。
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"FINISH\"}")
                .expert("");
        AgentGraphRegistry registry = DegradeTestHarness.registry(8, 8, 60000L, model);

        AgentGraphResult result = registry.run(DegradeTestHarness.GRAPH_ID,
                DegradeTestHarness.student(42L), "验证作者空产出");

        assertThat(result.status())
                .as("作者被派发过但没产出内容：这不是 completed")
                .isEqualTo(AgentGraphResult.STATUS_INCOMPLETE);
        assertThat(result.delivery())
                .as("交付物仍是显式兜底文案")
                .contains(AgentGraphResult.DEGRADE_LABEL)
                // 用户 2026-09-20：用户可见文案里不得出现英文短语或注册表节点名
                //（节点身份由 orchestration.finalAuthor() 与前端字典的「终稿节点」给出）。
                .doesNotContain("final author")
                .doesNotContain("t9_author");
    }

    /**
     * <strong>2026-09-18 假成功的第二处（用户可见的那一处）</strong>：没有可用交付物的运行
     * 必须通过 {@link AgentGraphResult#deliveredUsableContent()} 报出"没有可用交付物"，
     * 否则调用方拿 {@code degraded()} 当失败判据时，它会一路以成功落库。
     *
     * <p>线上证据：runs 94/95 落库为 {@code status=SUCCEEDED / degraded=0}，交付物却是
     * "[降级] 本次运行未产出交付物"。</p>
     *
     * <p>注意：自 2026-09-18 的 FINISH 改道修复之后，"作者一次都没跑"这种形状已经不可达
     * （{@code TracedSupervisorEdgeAction} 会把 FINISH 改成派发作者），因此这里用"作者被派发过、
     * 但返回空串"来表达同一个出口。{@code incomplete} 与 {@code degraded} 的区分仍然要守住。</p>
     */
    @Test
    void anIncompleteRunDoesNotClaimUsableContentButIsNotMarkedDegraded() {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"FINISH\"}", "{\"agent\":\"FINISH\"}")
                .expert("");
        AgentGraphResult result = DegradeTestHarness.registry(8, 8, 60000L, model)
                .run(DegradeTestHarness.GRAPH_ID, DegradeTestHarness.student(42L), "验证假成功判据");

        assertThat(result.status()).isEqualTo(AgentGraphResult.STATUS_INCOMPLETE);
        assertThat(result.deliveredUsableContent())
                .as("没有交付物的运行绝不能声称交付可用")
                .isFalse();
        assertThat(result.degraded())
                .as("但它也不是显式降级：轨迹导出里的降级率不该被它拉高")
                .isFalse();
    }

    /**
     * <strong>Important 3</strong>：非 §12.1 的降级出口也必须报出非空的失败类型。
     *
     * <p>provider 失败与路由失败不是三条护栏之一，但 §12.2 要求
     * {@code orchestration.guardrailTripped} 在<em>每一条</em>降级出口上都非空。</p>
     */
    @Test
    void providerAndRoutingExitsAlsoReportANonEmptyFailureKind() {
        DegradeTestHarness.ScriptedChatModel providerFailure = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"FINISH\"}")
                .failExpert(new IllegalStateException("provider exploded"));
        AgentGraphResult providerResult = DegradeTestHarness.registry(8, 8, 60000L, providerFailure)
                .run(DegradeTestHarness.GRAPH_ID, DegradeTestHarness.student(42L), "provider 失败");

        DegradeTestHarness.ScriptedChatModel routingFailure = new DegradeTestHarness.ScriptedChatModel()
                .route("not-json", "still-not-json", "{\"agent\":\"unknown_expert\"}");
        AgentGraphResult routingResult = DegradeTestHarness.registry(8, 8, 60000L, routingFailure)
                .run(DegradeTestHarness.GRAPH_ID, DegradeTestHarness.student(42L), "路由失败");

        assertThat(providerResult.orchestration().guardrailTripped())
                .as("provider 失败出口的 guardrailTripped 非空")
                .isEqualTo("provider");
        assertThat(routingResult.orchestration().guardrailTripped())
                .as("路由失败出口的 guardrailTripped 非空")
                .isEqualTo("routing");
        assertThat(providerResult.delivery()).contains("以下为降级输出");
        assertThat(routingResult.delivery()).contains("以下为降级输出");
    }

    /**
     * <strong>Important 4</strong>：作者已经交付之后图仍中止时，§13.1 的组合规则要求
     * “已生成的 delivery + 最小兜底文本”，而不是把作者写的整段丢掉。
     *
     * <p>触发路径：路由先让作者交付并上锁，第二次路由<em>再次请求同一个已上锁作者</em>，
     * 生产路由器当次拒绝并抛 {@code GraphRoutingException}——图在 finalize 之前中止。</p>
     */
    @Test
    void anAbortAfterTheAuthorDeliveredKeepsTheProducedDeliveryUnderTheNotice() {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"t9_author\"}")
                .expert(authorText());
        AgentGraphRegistry registry = DegradeTestHarness.registry(8, 8, 60000L, model);

        AgentGraphResult result = registry.run(DegradeTestHarness.GRAPH_ID,
                DegradeTestHarness.student(42L), "验证中止后保留已产出交付物");

        assertThat(result.status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(result.orchestration().guardrailTripped()).isEqualTo("routing");
        assertThat(result.delivery())
                .as("§13.1：已产出的交付物必须保留在组合交付物里")
                .contains(authorText());
        assertThat(result.delivery())
                .as("通知在前、原文在后，且写明原因")
                .startsWith(AgentGraphResult.DEGRADE_LABEL)
                .contains("以下为降级输出");
        assertThat(result.delivery())
                .as("原文出现在通知之后")
                .endsWith(authorText());
    }

    /** 维护性守卫：护栏名常量必须与 YAML guardrails 的键名逐字一致。 */
    @Test
    void guardrailNamesMatchTheYamlGuardrailKeys() {
        assertThat(AgentGraphGuardrail.KEYS)
                .containsExactly("maxRounds", "maxLlmCalls", "maxTotalTokens");
        assertThat(AgentGraphResult.DEGRADE_LABEL)
                .as("降级标注只有一个来源，护栏与结果装配共用它")
                .isEqualTo("[降级]");
    }

    /**
     * <strong>非法路由重试必须逐个计数</strong>（§6.5）。
     *
     * <p>Task 9 之前 {@code llm_call_count} 只在 Supervisor 节点入口 +1，而一次入口内路由器
     * 最多可以发起 3 次调用——于是 3 次真实调用只记 1。这里让脚本连续给非法值，
     * 断言护栏在同一入口内就能把第 2 次调用拦下，且结果里的计数恰为上限。</p>
     */
    @Test
    void illegalRoutingRetriesInsideOneSupervisorEntryAreCountedIndividually() {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("not-json", "still-not-json", "{\"agent\":\"unknown_expert\"}");
        AgentGraphRegistry registry = DegradeTestHarness.registry(8, 2, 60000L, model);

        AgentGraphResult result = registry.run(DegradeTestHarness.GRAPH_ID,
                DegradeTestHarness.student(42L), "验证非法重试计数");

        assertThat(result.orchestration().guardrailTripped())
                .as("同一次 Supervisor 入口内的第 3 次路由调用被模型调用护栏拦下")
                .isEqualTo("maxLlmCalls");
        assertThat(model.routeCalls())
                .as("恰好发生 2 次真实路由调用（= 上限），第 3 次没有发生")
                .isEqualTo(2);
        assertThat(result.orchestration().llmCallCount())
                .as("计数与真实调用次数一致：非法重试不再绕过计数")
                .isEqualTo(2);
        assertThat(result.orchestration().turns())
                .as("只推进了 1 轮：3 次调用发生在同一个 Supervisor 入口里")
                .isEqualTo(1);
    }

    /** 异步入口同样以显式降级收场，只是整份预算换成 §12.1 的 120 秒。 */
    @Test
    void theAsyncEntryAlsoReturnsTheDegradedResultInsteadOfThrowing() {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"FINISH\"}")
                .expert("占位交付物：仅用于验证编排。");
        AgentGraphRegistry registry = DegradeTestHarness.registry(1, 8, 60000L, model);

        AgentGraphResult result = registry.runAsync(DegradeTestHarness.GRAPH_ID,
                DegradeTestHarness.student(42L), "验证异步入口",
                GraphToolCallbackFactory.KnowledgeInputs.NONE);

        assertThat(result.status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(result.orchestration().guardrailTripped()).isEqualTo("maxRounds");
        assertThat(result.delivery()).isNotBlank();
    }

    /** 正常路径（不触发任何护栏）不得被误判成降级。 */
    @Test
    void aRunWithoutAnyTripIsNotDegraded() {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"FINISH\"}")
                .expert("占位交付物：仅用于验证编排。");
        AgentGraphRegistry registry = DegradeTestHarness.registry(8, 8, 60000L, model);

        AgentGraphResult result = registry.run(DegradeTestHarness.GRAPH_ID,
                DegradeTestHarness.student(42L), "正常路径");

        assertThat(result.status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(result.orchestration().guardrailTripped()).isEmpty();
        assertThat(result.orchestration().degraded()).isFalse();
        assertThat(result.orchestration().degradedReason()).isEmpty();
        assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::event)
                .doesNotContain(AgentTrajectoryEvent.GUARDRAIL);
    }

    /** 编排摘要的 M1 形态仍可读：新增字段不改变既有语义。 */
    @Test
    void theOrchestrationSummaryStillCarriesTheM1Fields() {
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"FINISH\"}")
                .expert("占位交付物：仅用于验证编排。");
        AgentGraphRegistry registry = DegradeTestHarness.registry(8, 8, 60000L, model);

        AgentOrchestration summary = registry.run(DegradeTestHarness.GRAPH_ID,
                DegradeTestHarness.student(42L), "正常路径").orchestration();

        assertThat(summary.graphId()).isEqualTo(DegradeTestHarness.GRAPH_ID);
        assertThat(summary.roleCode()).isEqualTo("STUDENT");
        assertThat(summary.turns()).isEqualTo(2);
        assertThat(summary.llmCallCount()).isEqualTo(3);
        assertThat(summary.finalAuthor()).isEqualTo("t9_author");
    }

    // ------------------------------------------------------------------
    // Minor 7 / New Minor 1 / promoted #2
    // ------------------------------------------------------------------

    /**
     * <strong>Minor 7</strong>：护栏事件在状态通道里<strong>恰好一条</strong>。
     *
     * <p>触发动作本身已经把它放进 {@code checkBeforeModelStep} 返回的状态更新（Supervisor 节点会
     * 把那份更新交给框架合并），条件边再写一次就会让同一个 seq 被 append 两次。这里跑一遍真实图，
     * 数最终状态里的 guardrail 事件条数。</p>
     */
    @Test
    void theGuardrailEventIsAppendedToTheStateChannelExactlyOnce() throws Exception {
        AgentGraphDefinition definition = DegradeTestHarness.definition(1, 8, 60000L);
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"FINISH\"}")
                .expert(authorText());
        TracedChatModel traced = new TracedChatModel(model, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(
                definition.graphId(), definition.roleCode());
        CompiledGraph graph = new AgentGraphBuilder(definition, traced, recorder).build();

        OverAllState state = graph.invoke(AgentGraphStateFactory.initialState(
                "验证护栏事件不重复", DegradeTestHarness.DELIVERY_KEY)).orElseThrow();

        assertThat(countGuardrailEvents(state))
                .as("状态通道里的 guardrail 事件必须恰好一条（条件边不得重复 append）")
                .isEqualTo(1L);
        assertThat(recorder.events()).extracting(AgentTrajectoryEvent::event)
                .filteredOn(AgentTrajectoryEvent.GUARDRAIL::equals)
                .as("recorder 是轨迹权威：也只有一条")
                .hasSize(1);
    }

    /**
     * <strong>New Minor 1</strong>：状态通道里的两个运行计数必须真的被写回。
     *
     * <p>护栏的两个检查点在 {@code TracedChatModel} 内部，它们返回的 Map 无法直接进状态通道；
     * 写入者因此必须落在节点更新上（Supervisor / 专家 / finalize）。缺了它，
     * {@code llm_call_count} 与 {@code total_tokens} 会从状态通道里消失。</p>
     */
    @Test
    void theStateChannelCarriesBothRunCounters() throws Exception {
        AgentGraphDefinition definition = DegradeTestHarness.definition(8, 8, 60000L);
        DegradeTestHarness.ScriptedChatModel model = new DegradeTestHarness.ScriptedChatModel()
                .route("{\"agent\":\"t9_author\"}", "{\"agent\":\"FINISH\"}")
                .expert(authorText());
        TracedChatModel traced = new TracedChatModel(model, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(
                definition.graphId(), definition.roleCode());
        CompiledGraph graph = new AgentGraphBuilder(definition, traced, recorder).build();

        OverAllState state = graph.invoke(AgentGraphStateFactory.initialState(
                "验证运行计数写回", DegradeTestHarness.DELIVERY_KEY)).orElseThrow();

        assertThat(state.value(AgentGraphStateKeys.LLM_CALL_COUNT).orElseThrow())
                .as("llm_call_count 必须有写入者且是 Integer（框架克隆契约）")
                .isInstanceOf(Integer.class)
                .isNotEqualTo(0);
        assertThat(state.value(AgentGraphStateKeys.TOTAL_TOKENS).orElseThrow())
                .as("total_tokens 必须有写入者且是 Integer")
                .isInstanceOf(Integer.class)
                .isNotEqualTo(0);
    }

    /**
     * <strong>Promoted #2</strong>：护栏必须真正 per-run——两个<em>并发</em>运行共享同一个
     * {@link TracedChatModel} Bean 时，任何一个运行的 tripped/计数都不得泄漏到另一个。
     *
     * <p>Task 15 会引入 4-worker 异步执行器，这正是生产形状。旧实现把护栏存在模型字段上，
     * 后一个 {@code build()} 会覆盖前一个运行正在用的护栏：A 运行（{@code maxLlmCalls=1}）
     * 会被 B 的宽松护栏掩护而<em>不再触发</em>，错误地返回 COMPLETED。</p>
     *
     * <p>首调用屏障把两个运行的第一次模型调用对齐，从而稳定覆盖“两次 build 都已完成、
     * 最后一次绑定生效”的那个窗口。</p>
     */
    @Test
    void concurrentRunsDoNotLeakGuardrailStateIntoEachOther() throws Exception {
        java.util.concurrent.CountDownLatch firstCallBarrier = new java.util.concurrent.CountDownLatch(2);
        DegradeTestHarness.ContentDrivenChatModel sharedStub =
                new DegradeTestHarness.ContentDrivenChatModel(firstCallBarrier);
        TracedChatModel sharedModel =
                new TracedChatModel(sharedStub, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);

        // A：maxLlmCalls=1，第二次调用（专家轮）必然越界 → 必须降级。
        AgentGraphRegistry strict = DegradeTestHarness.registry(8, 1, 60000L, sharedModel);
        // B：宽松上限 → 必须正常完成。
        AgentGraphRegistry relaxed = DegradeTestHarness.registry(8, 8, 60000L, sharedModel);

        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Future<AgentGraphResult> strictRun = pool.submit(() -> strict.run(
                    DegradeTestHarness.GRAPH_ID, DegradeTestHarness.student(42L), "严格运行"));
            java.util.concurrent.Future<AgentGraphResult> relaxedRun = pool.submit(() -> relaxed.run(
                    DegradeTestHarness.GRAPH_ID, DegradeTestHarness.student(42L), "宽松运行"));

            AgentGraphResult strictResult = strictRun.get(30, java.util.concurrent.TimeUnit.SECONDS);
            AgentGraphResult relaxedResult = relaxedRun.get(30, java.util.concurrent.TimeUnit.SECONDS);

            assertThat(strictResult.status())
                    .as("严格运行必须仍然触发 maxLlmCalls——它的护栏不能被并发运行覆盖")
                    .isEqualTo(AgentGraphResult.STATUS_DEGRADED);
            assertThat(strictResult.orchestration().guardrailTripped()).isEqualTo("maxLlmCalls");
            assertThat(strictResult.orchestration().llmCallCount())
                    .as("严格运行只发生 1 次被允许的调用")
                    .isEqualTo(1);

            assertThat(relaxedResult.status())
                    .as("宽松运行不得被并发运行触发的护栏判成降级")
                    .isEqualTo(AgentGraphResult.STATUS_COMPLETED);
            assertThat(relaxedResult.orchestration().guardrailTripped()).isEmpty();
            assertThat(relaxedResult.orchestration().llmCallCount())
                    .as("宽松运行有自己的计数（route → 专家 → route FINISH 共 3 次）")
                    .isEqualTo(3);
            assertThat(relaxedResult.delivery()).contains(authorText());
        }
        finally {
            pool.shutdownNow();
        }
    }

    private static long countGuardrailEvents(OverAllState state) {
        Object events = state.value(AgentGraphStateKeys.TRAJECTORY_EVENTS).orElse(null);
        if (!(events instanceof List<?> list)) {
            return 0L;
        }
        return list.stream()
                .filter(AgentTrajectoryEvent.class::isInstance)
                .map(AgentTrajectoryEvent.class::cast)
                .filter(event -> AgentTrajectoryEvent.GUARDRAIL.equals(event.event()))
                .count();
    }
}
