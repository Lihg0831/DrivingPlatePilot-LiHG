package com.jiakao.ydt.ai.chatagent;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Thread-safe per-round aggregator for streaming LLM responses across both DashScope native
 * and OpenAI-compatible streams.
 *
 * <p>All chunk mutations and finalization share one internal monitor and a {@code closed} gate,
 * preventing concurrent Reactor {@code onNext} writes from overlapping with timeout/disconnect
 * finalization.</p>
 */
public final class StreamToolCallAccumulator {

    private final Object lock = new Object();
    private final int round;
    private final StringBuilder textBuffer = new StringBuilder();
    private final List<ToolCallBuilder> toolBuilders = new ArrayList<>();
    private boolean sawAnyChunk = false;
    private boolean sawToolCall = false;
    private boolean closed = false;

    public StreamToolCallAccumulator() {
        this(0);
    }

    public StreamToolCallAccumulator(int round) {
        this.round = Math.max(0, round);
    }

    public void accept(ChatResponse chunk, Consumer<String> onTextDelta) {
        if (chunk == null || chunk.getResult() == null) {
            return;
        }
        AssistantMessage output = chunk.getResult().getOutput();
        if (output == null) {
            return;
        }
        synchronized (lock) {
            if (closed) {
                return;
            }
            sawAnyChunk = true;

            List<AssistantMessage.ToolCall> chunkCalls = output.getToolCalls();
            if (chunkCalls != null && !chunkCalls.isEmpty()) {
                sawToolCall = true;
                for (AssistantMessage.ToolCall tc : chunkCalls) {
                    if (tc != null) {
                        mergeToolCallLocked(tc);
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
    }

    public AccumulatedTurn finish() {
        synchronized (lock) {
            closed = true;
            List<AssistantMessage.ToolCall> finalized = new ArrayList<>(toolBuilders.size());
            int idx = 1;
            for (ToolCallBuilder b : toolBuilders) {
                String name = b.name.toString().trim();
                if (name.isEmpty()) {
                    continue;
                }
                String id = b.id.trim();
                if (id.isEmpty()) {
                    id = "home_call_r" + round + "_" + idx;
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
    }

    private void mergeToolCallLocked(AssistantMessage.ToolCall tc) {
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
            toolBuilders.add(new ToolCallBuilder(id, type, name, args));
            return;
        }

        // 2. Fragment without id: start a new call ONLY when the previous builder is already
        //    complete (or empty args) AND this chunk clearly introduces a new tool invocation;
        //    otherwise merge into the active builder (supports nameless continuation chunks that
        //    repeat the tool name or stream argument fragments).
        if (!toolBuilders.isEmpty()) {
            ToolCallBuilder last = toolBuilders.get(toolBuilders.size() - 1);
            String trimmedArgs = args.trim();
            boolean startsNewCall = !name.isEmpty()
                    && !last.name.isEmpty()
                    && last.isCompleteOrEmptyArgs()
                    && (!name.equals(last.name.toString()) || trimmedArgs.startsWith("{"));
            if (startsNewCall) {
                toolBuilders.add(new ToolCallBuilder("", type, name, args));
            } else {
                last.append(type, name, args);
            }
            return;
        }

        // 3. First tool call fragment without id
        toolBuilders.add(new ToolCallBuilder("", type, name, args));
    }

    static boolean isBalancedJsonObject(String raw) {
        if (raw == null) {
            return false;
        }
        String s = raw.trim();
        if (s.length() < 2 || s.charAt(0) != '{' || s.charAt(s.length() - 1) != '}') {
            return false;
        }
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (c == '\\' && inString) {
                escaped = true;
                continue;
            }
            if (c == '"') {
                inString = !inString;
                continue;
            }
            if (inString) {
                continue;
            }
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth < 0) {
                    return false;
                }
                if (depth == 0 && i < s.length() - 1) {
                    return false;
                }
            }
        }
        return depth == 0 && !inString;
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

        private boolean isCompleteOrEmptyArgs() {
            String cur = arguments.toString().trim();
            return cur.isEmpty() || isBalancedJsonObject(cur);
        }

        private void append(String nextType, String nextName, String nextArgs) {
            if (this.type.isEmpty() && nextType != null && !nextType.isEmpty()) {
                this.type = nextType;
            }
            if (nextName != null && !nextName.isEmpty()) {
                String currentName = this.name.toString();
                if (currentName.isEmpty()) {
                    this.name.append(nextName);
                } else if (nextName.startsWith(currentName)) {
                    this.name.setLength(0);
                    this.name.append(nextName);
                } else if (!nextName.equals(currentName)) {
                    this.name.append(nextName);
                }
            }
            if (nextArgs != null && !nextArgs.isEmpty()) {
                String current = this.arguments.toString().trim();
                String incoming = nextArgs.trim();
                if (!current.isEmpty() && incoming.equals(current) && isBalancedJsonObject(current)) {
                    return;
                }
                if (!current.isEmpty() && current.startsWith("{") && incoming.startsWith(current)) {
                    this.arguments.setLength(0);
                    this.arguments.append(nextArgs);
                    return;
                }
                // Handle cumulative JSON growth when previous snapshot closed '}' and next snapshot adds keys
                if (!current.isEmpty()
                        && isBalancedJsonObject(current)
                        && isBalancedJsonObject(incoming)
                        && incoming.length() >= current.length()
                        && incoming.startsWith(current.substring(0, current.length() - 1))) {
                    this.arguments.setLength(0);
                    this.arguments.append(nextArgs);
                    return;
                }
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
