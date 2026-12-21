package com.jiakao.ydt.ai.chatagent;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Aggregates one streaming LLM turn across both DashScope native and OpenAI-compatible streams.
 *
 * <p>Text deltas are forwarded immediately to {@code onTextDelta} as long as no tool calls have
 * appeared (Streaming-First). Once any tool call frame arrives, tool call fragments are merged
 * into complete {@link AssistantMessage.ToolCall} records and subsequent preamble text is muted.</p>
 */
public final class StreamToolCallAccumulator {

    private final StringBuilder textBuffer = new StringBuilder();
    private final List<ToolCallBuilder> toolBuilders = new ArrayList<>();
    private boolean sawAnyChunk = false;
    private boolean sawToolCall = false;

    public void accept(ChatResponse chunk, Consumer<String> onTextDelta) {
        if (chunk == null || chunk.getResult() == null) {
            return;
        }
        AssistantMessage output = chunk.getResult().getOutput();
        if (output == null) {
            return;
        }
        sawAnyChunk = true;

        List<AssistantMessage.ToolCall> chunkCalls = output.getToolCalls();
        if (chunkCalls != null && !chunkCalls.isEmpty()) {
            sawToolCall = true;
            for (AssistantMessage.ToolCall tc : chunkCalls) {
                if (tc != null) {
                    mergeToolCall(tc);
                }
            }
            return;
        }

        if (!sawToolCall) {
            String delta = output.getText();
            if (delta != null && !delta.isEmpty()) {
                textBuffer.append(delta);
                if (onTextDelta != null) {
                    onTextDelta.accept(delta);
                }
            }
        }
    }

    public AccumulatedTurn finish() {
        List<AssistantMessage.ToolCall> finalized = new ArrayList<>(toolBuilders.size());
        int idx = 1;
        for (ToolCallBuilder b : toolBuilders) {
            String name = b.name.toString().trim();
            if (name.isEmpty()) {
                continue;
            }
            String id = b.id.trim();
            if (id.isEmpty()) {
                id = "home_call_" + idx;
            }
            String type = b.type.isBlank() ? "function" : b.type.trim();
            String args = b.arguments.toString().trim();
            if (args.isEmpty()) {
                args = "{}";
            }
            finalized.add(new AssistantMessage.ToolCall(id, type, name, args));
            idx++;
        }
        return new AccumulatedTurn(textBuffer.toString(), List.copyOf(finalized), sawAnyChunk);
    }

    private void mergeToolCall(AssistantMessage.ToolCall tc) {
        String id = tc.id() == null ? "" : tc.id().trim();
        String type = tc.type() == null ? "" : tc.type().trim();
        String name = tc.name() == null ? "" : tc.name().trim();
        String args = tc.arguments() == null ? "" : tc.arguments();

        // 1. Match existing builder by exact non-blank id
        if (!id.isEmpty()) {
            for (ToolCallBuilder existing : toolBuilders) {
                if (id.equals(existing.id)) {
                    existing.append(type, name, args);
                    return;
                }
            }
            ToolCallBuilder created = new ToolCallBuilder(id, type, name, args);
            toolBuilders.add(created);
            return;
        }

        // 2. Fragment without id: if a new non-blank name arrives and the latest builder already has a name,
        //    start a new call (handles providers that emit complete tool calls without IDs);
        //    otherwise append argument/name fragments to the latest builder.
        if (!toolBuilders.isEmpty()) {
            ToolCallBuilder last = toolBuilders.get(toolBuilders.size() - 1);
            if (!name.isEmpty() && !last.name.isEmpty()) {
                toolBuilders.add(new ToolCallBuilder("", type, name, args));
            } else {
                last.append(type, name, args);
            }
            return;
        }

        // 3. First tool call fragment without id
        toolBuilders.add(new ToolCallBuilder("", type, name, args));
    }

    private static final class ToolCallBuilder {
        private final String id;
        private String type;
        private final StringBuilder name = new StringBuilder();
        private final StringBuilder arguments = new StringBuilder();

        private ToolCallBuilder(String id, String type, String name, String args) {
            this.id = id;
            this.type = type == null ? "" : type;
            if (name != null) {
                this.name.append(name);
            }
            if (args != null) {
                this.arguments.append(args);
            }
        }

        private void append(String nextType, String nextName, String nextArgs) {
            if (this.type.isEmpty() && nextType != null && !nextType.isEmpty()) {
                this.type = nextType;
            }
            if (nextName != null && !nextName.isEmpty() && !nextName.equals(this.name.toString())) {
                this.name.append(nextName);
            }
            if (nextArgs != null && !nextArgs.isEmpty()) {
                this.arguments.append(nextArgs);
            }
        }
    }

    public record AccumulatedTurn(
            String text,
            List<AssistantMessage.ToolCall> toolCalls,
            boolean sawAnyChunk) {

        public AccumulatedTurn {
            text = text == null ? "" : text;
            toolCalls = List.copyOf(toolCalls == null ? List.of() : toolCalls);
        }

        public boolean hasToolCalls() {
            return !toolCalls.isEmpty();
        }
    }
}
