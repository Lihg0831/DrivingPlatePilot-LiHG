package com.jiakao.ydt.agent.graph.runtime;

import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.util.List;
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
