package com.jiakao.ydt.agent.graph.runtime;

import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class TracedChatModelTest {

    @Test
    void pinsModelToQwenPlusForDefaultsAndEveryRequest() {
        RecordingChatModel delegate = new RecordingChatModel(
                ChatOptions.builder().model("qwen-max").temperature(0.9).build());
        TracedChatModel traced = new TracedChatModel(delegate, "qwen-plus");

        // Default options keep the delegate's shape but force the pinned model.
        assertThat(traced.getDefaultOptions().getModel()).isEqualTo("qwen-plus");
        assertThat(traced.getDefaultOptions().getTemperature()).isEqualTo(0.9);

        // A prompt with no options still carries the pinned model.
        traced.call(new Prompt("hello"));
        assertThat(delegate.lastOptions().getModel()).isEqualTo("qwen-plus");

        // A prompt whose options name a different model is still pinned, without
        // dropping the caller's other options.
        traced.call(new Prompt("hello", ChatOptions.builder().model("qwen-max").temperature(0.7).build()));
        assertThat(delegate.lastOptions().getModel()).isEqualTo("qwen-plus");
        assertThat(delegate.lastOptions().getTemperature()).isEqualTo(0.7);

        // Streaming applies the same pin.
        traced.stream(new Prompt("hello", ChatOptions.builder().model("qwen-max").build()));
        assertThat(delegate.lastOptions().getModel()).isEqualTo("qwen-plus");
    }

    @Test
    void preservesDifferentlyNamedPortableOptionMaxTokens() {
        RecordingChatModel delegate = new RecordingChatModel(
                ChatOptions.builder().model("qwen-max").build());
        TracedChatModel traced = new TracedChatModel(delegate, "qwen-plus");

        traced.call(new Prompt("hello", ChatOptions.builder().model("qwen-max").maxTokens(500).build()));

        assertThat(delegate.lastOptions().getModel()).isEqualTo("qwen-plus");
        assertThat(delegate.lastOptions().getMaxTokens()).isEqualTo(500);
    }

    @Test
    void preservesToolCallingOptionsWhenPinning() {
        RecordingChatModel delegate = new RecordingChatModel(
                ChatOptions.builder().model("qwen-max").build());
        TracedChatModel traced = new TracedChatModel(delegate, "qwen-plus");

        DashScopeChatOptions toolOptions = new DashScopeChatOptions();
        toolOptions.setModel("qwen-max");
        toolOptions.setToolNames(Set.of("STUDENT_PROFILE", "WRONG_BOOK"));

        traced.call(new Prompt("hello", toolOptions));

        assertThat(delegate.lastOptions().getModel()).isEqualTo("qwen-plus");
        assertThat(delegate.lastOptions().getToolNames())
                .containsExactlyInAnyOrder("STUDENT_PROFILE", "WRONG_BOOK");
    }

    /**
     * M1：pin 必须是<strong>拷贝</strong>，绝不能别名调用方或 delegate 的实例。
     *
     * <p>{@code ModelOptionsUtils.copyToTarget} 在源已经是 {@code DashScopeChatOptions} 时
     * 直接返回源对象（{@code source.getClass().isAssignableFrom(targetClazz)}），于是
     * {@code setModel("qwen-plus")} 会写回调用方的 options，并通过 {@code getDefaultOptions()}
     * 写回被包装 delegate bean 的实时默认 options。</p>
     */
    @Test
    void pinningNeverAliasesTheCallerOptionsOrTheDelegateDefaults() {
        DashScopeChatOptions delegateDefaults = new DashScopeChatOptions();
        delegateDefaults.setModel("qwen-max");
        delegateDefaults.setTemperature(0.9);
        RecordingChatModel delegate = new RecordingChatModel(delegateDefaults);
        TracedChatModel traced = new TracedChatModel(delegate, "qwen-plus");

        DashScopeChatOptions callerOptions = new DashScopeChatOptions();
        callerOptions.setModel("qwen-max");
        callerOptions.setTemperature(0.3);
        callerOptions.setToolNames(Set.of("STUDENT_PROFILE"));

        traced.call(new Prompt("hello", callerOptions));

        assertThat(callerOptions.getModel())
                .as("调用方的 options 不得被 pin 就地改写")
                .isEqualTo("qwen-max");
        assertThat(callerOptions.getTemperature()).isEqualTo(0.3);
        assertThat(delegate.lastOptions()).isNotSameAs(callerOptions);
        assertThat(delegate.lastOptions().getModel()).isEqualTo("qwen-plus");
        assertThat(delegate.lastOptions().getTemperature())
                .as("除了 model 之外的选项必须原样保留")
                .isEqualTo(0.3);
        assertThat(delegate.lastOptions().getToolNames()).containsExactly("STUDENT_PROFILE");

        assertThat(traced.getDefaultOptions()).isNotSameAs(delegateDefaults);
        assertThat(traced.getDefaultOptions().getModel()).isEqualTo("qwen-plus");
        assertThat(delegateDefaults.getModel())
                .as("delegate bean 的实时默认 options 不得被 pin 就地改写")
                .isEqualTo("qwen-max");
        assertThat(delegateDefaults.getTemperature()).isEqualTo(0.9);
    }

    @Test
    void pinsOptionsToOpenAiChatOptionsForOpenAiCompatibleProviderWithoutAliasingAndPreservesToolCallingFields() {
        OpenAiChatOptions delegateDefaults = OpenAiChatOptions.builder()
                .model("gpt-3.5-turbo")
                .temperature(0.8)
                .build();
        GenericRecordingChatModel delegate = new GenericRecordingChatModel(delegateDefaults);
        TracedChatModel traced = new TracedChatModel(
                delegate, "deepseek-chat", AgentModelProvider.OPENAI_COMPATIBLE, null);

        // 1. Default options produce a fresh OpenAiChatOptions with pinned model without mutating delegate defaults
        ChatOptions tracedDefaults = traced.getDefaultOptions();
        assertThat(tracedDefaults).isInstanceOf(OpenAiChatOptions.class).isNotSameAs(delegateDefaults);
        assertThat(tracedDefaults.getModel()).isEqualTo("deepseek-chat");
        assertThat(tracedDefaults.getTemperature()).isEqualTo(0.8);
        assertThat(delegateDefaults.getModel()).isEqualTo("gpt-3.5-turbo");

        // 2. ToolCallingChatOptions source copies all tool-calling + portable fields into a fresh OpenAiChatOptions
        ToolCallback callback = dummyToolCallback("MOCK_EXAM_STATS");
        ToolCallingChatOptions callerToolOptions = ToolCallingChatOptions.builder()
                .model("other-model")
                .toolCallbacks(List.of(callback))
                .toolNames(Set.of("MOCK_EXAM_STATS"))
                .toolContext(Map.of("role", "STUDENT"))
                .internalToolExecutionEnabled(false)
                .temperature(0.25)
                .topP(0.85)
                .maxTokens(1024)
                .stopSequences(List.of("STOP_HERE"))
                .frequencyPenalty(0.4)
                .presencePenalty(0.2)
                .build();

        traced.call(new Prompt("hello", callerToolOptions));

        assertThat(callerToolOptions.getModel()).isEqualTo("other-model");
        assertThat(delegate.lastOptions()).isInstanceOf(OpenAiChatOptions.class).isNotSameAs(callerToolOptions);
        OpenAiChatOptions pinned = (OpenAiChatOptions) delegate.lastOptions();
        assertThat(pinned.getModel()).isEqualTo("deepseek-chat");
        assertThat(pinned.getToolCallbacks()).containsExactly(callback);
        assertThat(pinned.getToolNames()).containsExactly("MOCK_EXAM_STATS");
        assertThat(pinned.getToolContext()).containsEntry("role", "STUDENT");
        assertThat(pinned.getInternalToolExecutionEnabled()).isFalse();
        assertThat(pinned.getTemperature()).isEqualTo(0.25);
        assertThat(pinned.getTopP()).isEqualTo(0.85);
        assertThat(pinned.getMaxTokens()).isEqualTo(1024);
        assertThat(pinned.getStopSequences()).containsExactly("STOP_HERE");
        assertThat(pinned.getFrequencyPenalty()).isEqualTo(0.4);
        assertThat(pinned.getPresencePenalty()).isEqualTo(0.2);

        // 3. OpenAiChatOptions source is copied non-aliasing
        OpenAiChatOptions callerOpenAi = OpenAiChatOptions.builder()
                .model("gpt-4")
                .temperature(0.1)
                .toolCallbacks(List.of(callback))
                .internalToolExecutionEnabled(false)
                .build();
        traced.call(new Prompt("hi", callerOpenAi));
        assertThat(callerOpenAi.getModel()).isEqualTo("gpt-4");
        assertThat(delegate.lastOptions()).isInstanceOf(OpenAiChatOptions.class).isNotSameAs(callerOpenAi);
        assertThat(delegate.lastOptions().getModel()).isEqualTo("deepseek-chat");
        assertThat(((OpenAiChatOptions) delegate.lastOptions()).getToolCallbacks()).containsExactly(callback);
        assertThat(((OpenAiChatOptions) delegate.lastOptions()).getInternalToolExecutionEnabled()).isFalse();
    }

    @Test
    void pinsOptionsToDashScopeNativeEvenWhenCallerSuppliesOpenAiOrToolCallingOptions() {
        GenericRecordingChatModel delegate = new GenericRecordingChatModel(
                DashScopeChatOptions.builder().withModel("qwen-max").build());
        TracedChatModel traced = new TracedChatModel(
                delegate, "qwen-plus", AgentModelProvider.DASHSCOPE_NATIVE, null);

        ToolCallback callback = dummyToolCallback("WRONG_BOOK");
        OpenAiChatOptions callerOptions = OpenAiChatOptions.builder()
                .model("gpt-4o")
                .temperature(0.35)
                .topP(0.9)
                .maxTokens(777)
                .stop(List.of("END"))
                .frequencyPenalty(0.1)
                .presencePenalty(0.2)
                .toolCallbacks(List.of(callback))
                .toolNames(Set.of("WRONG_BOOK"))
                .toolContext(Map.of("k", "v"))
                .internalToolExecutionEnabled(false)
                .build();

        traced.call(new Prompt("hello", callerOptions));

        assertThat(callerOptions.getModel()).isEqualTo("gpt-4o");
        assertThat(delegate.lastOptions()).isInstanceOf(DashScopeChatOptions.class).isNotSameAs(callerOptions);
        DashScopeChatOptions pinned = (DashScopeChatOptions) delegate.lastOptions();
        assertThat(pinned.getModel()).isEqualTo("qwen-plus");
        assertThat(pinned.getTemperature()).isEqualTo(0.35);
        assertThat(pinned.getTopP()).isEqualTo(0.9);
        assertThat(pinned.getMaxTokens()).isEqualTo(777);
        assertThat(pinned.getStop()).containsExactly("END");
        assertThat(pinned.getToolCallbacks()).containsExactly(callback);
        assertThat(pinned.getToolNames()).containsExactly("WRONG_BOOK");
        assertThat(pinned.getToolContext()).containsEntry("k", "v");
        assertThat(pinned.getInternalToolExecutionEnabled()).isFalse();
    }

    private static ToolCallback dummyToolCallback(String name) {
        return new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return DefaultToolDefinition.builder()
                        .name(name)
                        .description("dummy tool")
                        .inputSchema("{\"type\":\"object\",\"properties\":{}}")
                        .build();
            }

            @Override
            public String call(String toolInput) {
                return "{}";
            }
        };
    }

    private static final class GenericRecordingChatModel implements ChatModel {

        private final ChatOptions defaultOptions;
        private final AtomicReference<ChatOptions> lastOptions = new AtomicReference<>();

        GenericRecordingChatModel(ChatOptions defaultOptions) {
            this.defaultOptions = defaultOptions;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            lastOptions.set(prompt.getOptions());
            return new ChatResponse(List.of());
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            lastOptions.set(prompt.getOptions());
            return Flux.just(new ChatResponse(List.of()));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return defaultOptions;
        }

        ChatOptions lastOptions() {
            return lastOptions.get();
        }
    }

    private static final class RecordingChatModel implements ChatModel {

        private final ChatOptions defaultOptions;
        private final AtomicReference<DashScopeChatOptions> lastOptions = new AtomicReference<>();

        RecordingChatModel(ChatOptions defaultOptions) {
            this.defaultOptions = defaultOptions;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            lastOptions.set((DashScopeChatOptions) prompt.getOptions());
            return new ChatResponse(List.of());
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            lastOptions.set((DashScopeChatOptions) prompt.getOptions());
            return Flux.just(new ChatResponse(List.of()));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return defaultOptions;
        }

        DashScopeChatOptions lastOptions() {
            return lastOptions.get();
        }
    }
}
