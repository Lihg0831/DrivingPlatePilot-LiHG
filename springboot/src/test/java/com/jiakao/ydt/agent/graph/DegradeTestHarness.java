package com.jiakao.ydt.agent.graph;

import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import reactor.core.publisher.Flux;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Task 9 的离线降级/护栏测试脚手架（不属于生产代码）。
 *
 * <p>它只做三件事，全部离线、不触网：</p>
 * <ol>
 *   <li>按给定 guardrails 生成一份最小的 {@code agent-graphs.yml}（supervisor + 一个普通专家
 *       + 一个 final author），走<strong>生产</strong> loader/validator；</li>
 *   <li>用脚本化的 stub {@link ChatModel} 把图驱动到指定出口；</li>
 *   <li>组装生产 {@link AgentGraphRegistry}（唯一模型入口是 {@link TracedChatModel}）。</li>
 * </ol>
 *
 * <p><b>不启用 Spring 上下文</b>：Registry 的镶嵌装配缝已经足够表达生产行为，而
 * {@code ApplicationContextRunner} 注册 YAML 资源 Bean 的地方<em>没有泛型类型信息</em>
 * （{@code withBean(..., Resource.class, ...)}），资源绑定在测试上下文里会直接
 * {@code NoSuchBeanDefinitionException}。这里改用 {@link com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader}
 * 直接读取同一份 YAML 文本，因此严格绑定与校验语义与生产完全一致。</p>
 */
final class DegradeTestHarness {

    /** 脚手架图的 graphId。 */
    static final String GRAPH_ID = "task9_guardrail_graph";

    /** 脚手架图唯一 final author 的 output key。 */
    static final String DELIVERY_KEY = "t9_delivery";

    private DegradeTestHarness() {
    }

    /**
     * 生成脚手架 YAML（不预留 final author 额度）。
     *
     * @param maxRounds      {@code guardrails.maxRounds}
     * @param maxLlmCalls    {@code guardrails.maxLlmCalls}
     * @param maxTotalTokens {@code guardrails.maxTotalTokens}
     */
    static String yaml(int maxRounds, int maxLlmCalls, long maxTotalTokens) {
        // 脚手架预算都很短（几秒），因此预留写 0 表示"不预留"：显式写 0 避免给这些
        // 护栏/降级测试引入第二个变量（AgentGraphBuilder 在预留 ≥ 预算时也会按无预留处理）。
        return yaml(maxRounds, maxLlmCalls, maxTotalTokens, 0L);
    }

    /**
     * 生成脚手架 YAML（可指定 final author 的专属预留）。
     *
     * @param finalAuthorReserveMillis {@code guardrails.finalAuthorReserveMillis}
     */
    static String yaml(int maxRounds, int maxLlmCalls, long maxTotalTokens,
                       long finalAuthorReserveMillis) {
        return """
                graphs:
                  - graphId: %s
                    roleCode: STUDENT
                    agentType: STUDENT_DRIVING
                    supervisor:
                      name: t9_supervisor
                      system_prompt: |
                        这是 Task 9 护栏测试的占位调度者，只做路由决策，不产出交付物。
                      instruction: 基于当前进度决定下一步调用哪个占位节点，或返回 FINISH。
                      allowed_targets: [t9_author, FINISH]
                    experts:
                      - name: t9_author
                        description: Task 9 护栏测试的占位最终作者
                        system_prompt: |
                          这是占位最终作者，仅用于验证编排与降级，不产出任何业务结论。
                        output_key: %s
                        tools: []
                        is_final_author: true
                    guardrails:
                      maxRounds: %d
                      maxLlmCalls: %d
                      maxTotalTokens: %d
                      finalAuthorReserveMillis: %d
                """.formatted(GRAPH_ID, DELIVERY_KEY, maxRounds, maxLlmCalls, maxTotalTokens,
                finalAuthorReserveMillis);
    }

    static AgentGraphDefinition definition(int maxRounds, int maxLlmCalls, long maxTotalTokens) {
        return new AgentGraphConfigurationLoader(yamlResource(maxRounds, maxLlmCalls, maxTotalTokens))
                .load().get(0);
    }

    /**
     * 生产装载路径：严格 loader/validator + 唯一 {@link TracedChatModel} 入口。
     *
     * <p>工具名集合为空：脚手架图不声明工具，因此四道门不需要真实工具 Bean。</p>
     */
    static AgentGraphRegistry registry(int maxRounds, int maxLlmCalls, long maxTotalTokens, ChatModel stub) {
        return registry(maxRounds, maxLlmCalls, maxTotalTokens,
                new TracedChatModel(stub, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL));
    }

    /**
     * 复用同一个 {@link TracedChatModel} 装配 registry（并发隔离测试用）。
     *
     * <p>两个并发运行共享同一个模型 Bean——正是 {@code AgentGraphRegistry} 在生产里的形状，
     * 也正是“护栏不能挂在模型字段上”要防的场景。</p>
     */
    static AgentGraphRegistry registry(int maxRounds, int maxLlmCalls, long maxTotalTokens,
                                       TracedChatModel traced) {
        return new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(yamlResource(maxRounds, maxLlmCalls, maxTotalTokens)),
                new AgentGraphConfigurationValidator(List.of(), List.of(),
                        AgentGraphConfigurationValidator.featureFlags(new AiAgentProperties())),
                traced,
                new StudentAgentScopeResolver());
    }

    static Resource yamlResource(int maxRounds, int maxLlmCalls, long maxTotalTokens) {
        return new ByteArrayResource(
                yaml(maxRounds, maxLlmCalls, maxTotalTokens).getBytes(StandardCharsets.UTF_8));
    }

    static SecurityUser student(long id) {
        return new SecurityUser(id, "student", "", "STUDENT", null, true);
    }

    /**
     * 确定性脚本模型：先给 Supervisor 一条路由决策，再给专家/final author 一段输出。
     *
     * <p>请求内容判定与生产 {@code LlmParticipationTest} 一致：带 {@code Allowed targets:} 的
     * system message 是 Supervisor 路由请求，其余是专家的 ReAct 轮次。</p>
     */
    static final class ScriptedChatModel implements ChatModel {

        private final List<Prompt> prompts = new CopyOnWriteArrayList<>();
        private final List<String> routeDecisions = new ArrayList<>();
        private final List<String> expertReplies = new ArrayList<>();
        private final AtomicInteger routeCalls = new AtomicInteger();
        private final AtomicInteger expertCalls = new AtomicInteger();
        private volatile RuntimeException routeFailure;
        private volatile RuntimeException expertFailure;

        /** 追加一条 Supervisor 路由决策（按调用序回放）。 */
        ScriptedChatModel route(String decision, String... more) {
            routeDecisions.add(decision);
            routeDecisions.addAll(List.of(more));
            return this;
        }

        /** 追加一段专家/final author 输出（按调用序回放）。 */
        ScriptedChatModel expert(String reply, String... more) {
            expertReplies.add(reply);
            expertReplies.addAll(List.of(more));
            return this;
        }

        ScriptedChatModel failRoute(RuntimeException failure) {
            this.routeFailure = failure;
            return this;
        }

        ScriptedChatModel failExpert(RuntimeException failure) {
            this.expertFailure = failure;
            return this;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            return next(prompt);
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(next(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().model(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL).build();
        }

        int calls() {
            return prompts.size();
        }

        int routeCalls() {
            return routeCalls.get();
        }

        int expertCalls() {
            return expertCalls.get();
        }

        List<Prompt> prompts() {
            return List.copyOf(prompts);
        }

        private ChatResponse next(Prompt prompt) {
            prompts.add(prompt);
            if (isRoute(prompt)) {
                routeCalls.incrementAndGet();
                if (routeFailure != null) {
                    throw routeFailure;
                }
                if (routeDecisions.isEmpty()) {
                    throw new IllegalStateException("脚手架路由脚本已耗尽（第 " + prompts.size() + " 次调用）");
                }
                return response(routeDecisions.remove(0));
            }
            expertCalls.incrementAndGet();
            if (expertFailure != null) {
                throw expertFailure;
            }
            if (expertReplies.isEmpty()) {
                throw new IllegalStateException("脚手架专家脚本已耗尽（第 " + prompts.size() + " 次调用）");
            }
            return response(expertReplies.remove(0));
        }

        private static boolean isRoute(Prompt prompt) {
            return systemText(prompt).contains("Allowed targets:");
        }

        static String systemText(Prompt prompt) {
            return prompt.getInstructions().stream()
                    .filter(SystemMessage.class::isInstance)
                    .map(Message::getText)
                    .findFirst()
                    .orElse("");
        }

        static String userText(Prompt prompt) {
            List<Message> instructions = prompt.getInstructions();
            for (int index = instructions.size() - 1; index >= 0; index--) {
                if (instructions.get(index) instanceof UserMessage userMessage) {
                    return userMessage.getText() == null ? "" : userMessage.getText();
                }
            }
            return "";
        }

        private static ChatResponse response(String text) {
            return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
        }
    }
    /**
     * 决策脚本：第一次路由选最终作者；此后锁定，Supervisor 必须看到闭集里已经没有它，
     * 于是只能返回 FINISH。{@code FinalAuthorLockoutTest} 用它证明“锁后模型再要也不给”。
     */
    static String lockAwareRouteDecision(String userText) {
        return userText.contains("final author is locked")
                ? "{\"agent\":\"FINISH\"}"
                : "{\"agent\":\"t9_author\"}";
    }

    /**
     * <strong>无状态、按请求内容分派</strong>的 stub provider（并发隔离测试用）。
     *
     * <p>{@link ScriptedChatModel} 按调用序回放，两个并发运行共享它就会互相抢脚本；
     * 而“护栏是否 per-run”的测试<em>必须</em>让两个运行共享同一个 {@link TracedChatModel}。
     * 因此这里按请求内容决策，不保留任何跨调用状态：</p>
     * <ul>
     *   <li>路由请求：闭集里已经没有 final author（提示词含 {@code final author is locked}）
     *       → {@code FINISH}；否则 → 选 {@code t9_author}；</li>
     *   <li>专家请求：固定输出 {@link NoLegacyOrchestrationOnDegradeTest#AUTHOR_TEXT}。</li>
     * </ul>
     *
     * <p>可选的首调用屏障用来把两个运行“同时”推进到第一次模型调用，从而稳定地覆盖
     * “两次 build 都已完成、护栏最后一次绑定生效”的那个窗口。</p>
     */
    static final class ContentDrivenChatModel implements ChatModel {

        private final java.util.concurrent.CountDownLatch firstCallBarrier;
        private final AtomicInteger calls = new AtomicInteger();

        ContentDrivenChatModel() {
            this(null);
        }

        ContentDrivenChatModel(java.util.concurrent.CountDownLatch firstCallBarrier) {
            this.firstCallBarrier = firstCallBarrier;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            awaitFirstCallBarrier();
            return dispatch(prompt);
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            awaitFirstCallBarrier();
            return Flux.just(dispatch(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().model(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL).build();
        }

        int calls() {
            return calls.get();
        }

        private void awaitFirstCallBarrier() {
            if (firstCallBarrier == null) {
                return;
            }
            firstCallBarrier.countDown();
            try {
                if (!firstCallBarrier.await(10, java.util.concurrent.TimeUnit.SECONDS)) {
                    throw new IllegalStateException("并发测试的首调用屏障超时");
                }
            }
            catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("并发测试被中断", ex);
            }
        }

        private ChatResponse dispatch(Prompt prompt) {
            calls.incrementAndGet();
            String system = ScriptedChatModel.systemText(prompt);
            if (!system.contains("Allowed targets:")) {
                return ScriptedChatModel.response(NoLegacyOrchestrationOnDegradeTest.AUTHOR_TEXT);
            }
            String user = ScriptedChatModel.userText(prompt);
            return ScriptedChatModel.response(
                    lockAwareRouteDecision(system + "\n" + user));
        }
    }
}
