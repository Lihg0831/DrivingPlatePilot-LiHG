package com.jiakao.ydt.ai.chatagent;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class StreamToolCallAccumulatorTest {

    @Test
    void streamsPlainTextImmediatelyWhenNoToolCallsOccur() {
        StreamToolCallAccumulator acc = new StreamToolCallAccumulator();
        List<String> deltas = new ArrayList<>();

        acc.accept(textChunk("你好"), deltas::add);
        acc.accept(textChunk("，欢迎咨询驾考问题。"), deltas::add);

        StreamToolCallAccumulator.AccumulatedTurn turn = acc.finish();
        assertThat(deltas).containsExactly("你好", "，欢迎咨询驾考问题。");
        assertThat(turn.text()).isEqualTo("你好，欢迎咨询驾考问题。");
        assertThat(turn.toolCalls()).isEmpty();
        assertThat(turn.hasToolCalls()).isFalse();
    }

    @Test
    void aggregatesFragmentedOpenAiStyleToolCallChunksAndSuppressesSubsequentPreambleText() {
        StreamToolCallAccumulator acc = new StreamToolCallAccumulator();
        List<String> deltas = new ArrayList<>();

        acc.accept(toolChunk(List.of(
                new AssistantMessage.ToolCall("call_1", "function", "get_my_wrong_book", "{\"sub"))), deltas::add);
        acc.accept(toolChunk(List.of(
                new AssistantMessage.ToolCall("", "function", "", "ject\":1,\"limit\":5}"))), deltas::add);
        acc.accept(toolChunk(List.of(
                new AssistantMessage.ToolCall("call_2", "function", "get_my_mock_exam_stats", "{\"days\":90}"))), deltas::add);
        // Any trailing text after tool_calls started must not be emitted as streaming final deltas
        acc.accept(textChunk("思考中"), deltas::add);

        StreamToolCallAccumulator.AccumulatedTurn turn = acc.finish();
        assertThat(deltas).isEmpty();
        assertThat(turn.hasToolCalls()).isTrue();
        assertThat(turn.toolCalls()).hasSize(2);
        assertThat(turn.toolCalls().get(0).id()).isEqualTo("call_1");
        assertThat(turn.toolCalls().get(0).name()).isEqualTo("get_my_wrong_book");
        assertThat(turn.toolCalls().get(0).arguments()).isEqualTo("{\"subject\":1,\"limit\":5}");
        assertThat(turn.toolCalls().get(1).id()).isEqualTo("call_2");
        assertThat(turn.toolCalls().get(1).name()).isEqualTo("get_my_mock_exam_stats");
        assertThat(turn.toolCalls().get(1).arguments()).isEqualTo("{\"days\":90}");
    }

    @Test
    void normalizesCompleteDashScopeToolCallsWithBlankArgumentsOrMissingId() {
        StreamToolCallAccumulator acc = new StreamToolCallAccumulator();
        List<String> deltas = new ArrayList<>();

        acc.accept(toolChunk(List.of(
                new AssistantMessage.ToolCall("", "function", "get_my_student_profile", ""))), deltas::add);

        StreamToolCallAccumulator.AccumulatedTurn turn = acc.finish();
        assertThat(turn.hasToolCalls()).isTrue();
        assertThat(turn.toolCalls()).hasSize(1);
        assertThat(turn.toolCalls().get(0).id()).isNotBlank();
        assertThat(turn.toolCalls().get(0).name()).isEqualTo("get_my_student_profile");
        assertThat(turn.toolCalls().get(0).arguments()).isEqualTo("{}");
    }

    private static ChatResponse textChunk(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    private static ChatResponse toolChunk(List<AssistantMessage.ToolCall> calls) {
        AssistantMessage msg = AssistantMessage.builder()
                .content("")
                .properties(Map.of())
                .toolCalls(calls)
                .build();
        return new ChatResponse(List.of(new Generation(msg)));
    }
}
