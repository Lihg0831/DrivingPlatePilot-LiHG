package com.jiakao.ydt.ai.chatagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bounded, role-enforcing parallel executor for homepage chat agent read-only tools.
 *
 * <p>Uses a dedicated daemon pool ({@code home-chat-tools-*}), per-batch concurrency semaphore,
 * per-tool timeout, same-batch deduplication, and strict character budgeting.</p>
 */
@Component
public class HomeChatToolExecutor {

    private static final Logger log = LoggerFactory.getLogger(HomeChatToolExecutor.class);
    private static final String DENIED_RESPONSE = "{\"error\":\"当前身份无权访问该数据，请仅基于已授权数据作答\"}";
    private static final String UNAVAILABLE_RESPONSE = "{\"unavailable\":true,\"message\":\"该项数据暂时无法读取，请如实向用户说明\"}";
    private static final String QUOTA_RESPONSE = "{\"notice\":\"本轮查询次数已达上限，请直接基于已获取数据回答\"}";

    private final HomeChatToolCatalog catalog;
    private final HomeChatReadRepository repository;
    private final HomeChatAgentProperties properties;
    private final ObjectMapper canonicalMapper;
    private final ThreadPoolExecutor pool;

    public HomeChatToolExecutor(
            HomeChatToolCatalog catalog,
            HomeChatReadRepository repository,
            HomeChatAgentProperties properties,
            ObjectMapper objectMapper) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.repository = Objects.requireNonNull(repository, "repository");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.canonicalMapper = Objects.requireNonNull(objectMapper, "objectMapper")
                .copy()
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
        AtomicInteger seq = new AtomicInteger(1);
        ThreadFactory factory = runnable -> {
            Thread t = new Thread(runnable, "home-chat-tools-" + seq.getAndIncrement());
            t.setDaemon(true);
            return t;
        };
        this.pool = new ThreadPoolExecutor(
                2, 6, 30L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(32),
                factory,
                new ThreadPoolExecutor.AbortPolicy());
    }

    @PreDestroy
    public void destroy() {
        pool.shutdownNow();
    }

    /**
     * Builds a user-facing Chinese progress message for authorized tools in the current batch.
     * Never includes internal English tool names or SQL table names.
     */
    public String buildStatusMessage(HomeChatToolContext ctx, List<AssistantMessage.ToolCall> calls) {
        if (ctx == null || calls == null || calls.isEmpty()) {
            return null;
        }
        Set<HomeChatToolDefinition> distinctDefs = new LinkedHashSet<>();
        for (AssistantMessage.ToolCall call : calls) {
            if (call == null || call.name() == null) {
                continue;
            }
            catalog.find(call.name())
                    .filter(def -> def.isAllowedForRole(ctx.roleCode()))
                    .ifPresent(distinctDefs::add);
        }
        if (distinctDefs.isEmpty()) {
            return null;
        }
        if (distinctDefs.size() == 1) {
            return distinctDefs.iterator().next().statusLabel();
        }
        List<String> labels = distinctDefs.stream()
                .map(HomeChatToolDefinition::dataSourceLabel)
                .distinct()
                .toList();
        return "正在查询" + String.join("、", labels) + "…";
    }

    public ToolBatchResult executeBatch(
            HomeChatToolContext ctx,
            List<AssistantMessage.ToolCall> calls,
            int remainingCallQuota) {
        Objects.requireNonNull(ctx, "ctx");
        if (calls == null || calls.isEmpty()) {
            return new ToolBatchResult(List.of(), null, 0);
        }

        int concurrency = Math.max(1, Math.min(4, properties.getToolConcurrency()));
        long timeoutMs = Math.max(50L, properties.getToolTimeoutMillis());
        int quota = Math.max(0, remainingCallQuota);
        Semaphore batchSemaphore = new Semaphore(concurrency);
        String statusSummary = buildStatusMessage(ctx, calls);

        List<CallSlot> slots = new ArrayList<>(calls.size());
        Map<String, ScheduledExecution> dedupExecutions = new LinkedHashMap<>();
        int executedCount = 0;

        for (int i = 0; i < calls.size(); i++) {
            AssistantMessage.ToolCall call = calls.get(i);
            String callId = (call == null || call.id() == null || call.id().isBlank())
                    ? "call_" + (i + 1)
                    : call.id().trim();
            String toolName = call == null || call.name() == null ? "" : call.name().trim();

            Optional<HomeChatToolDefinition> defOpt = catalog.find(toolName);
            if (defOpt.isEmpty() || !defOpt.get().isAllowedForRole(ctx.roleCode())) {
                log.warn("home_chat_tool_denied role={} tool={}", ctx.roleCode(), safeLogName(toolName));
                slots.add(CallSlot.immediate(callId, toolName, DENIED_RESPONSE));
                continue;
            }

            HomeChatToolDefinition def = defOpt.get();
            JsonNode parsedArgs = parseArgs(call.arguments());
            String dedupKey = toolName + "|" + canonicalJson(parsedArgs);

            ScheduledExecution existing = dedupExecutions.get(dedupKey);
            if (existing != null) {
                slots.add(CallSlot.shared(callId, toolName, existing));
                continue;
            }

            if (executedCount >= quota) {
                slots.add(CallSlot.immediate(callId, toolName, QUOTA_RESPONSE));
                continue;
            }

            executedCount++;
            ScheduledExecution scheduled = submitToolExecution(ctx, def, parsedArgs, batchSemaphore);
            dedupExecutions.put(dedupKey, scheduled);
            slots.add(CallSlot.shared(callId, toolName, scheduled));
        }

        // Resolve all scheduled executions with bounded per-tool timeout and interrupt propagation
        boolean interrupted = false;
        for (ScheduledExecution execution : dedupExecutions.values()) {
            if (interrupted) {
                execution.cancel();
                execution.resolveImmediate(UNAVAILABLE_RESPONSE);
                continue;
            }
            if (execution.future == null) {
                continue;
            }
            try {
                HomeChatReadRepository.ReadResult readResult = execution.future.get(timeoutMs, TimeUnit.MILLISECONDS);
                if (readResult == null) {
                    execution.resolveImmediate(UNAVAILABLE_RESPONSE);
                } else {
                    int maxChars = HomeChatToolCatalog.SEARCH_DRIVING_KNOWLEDGE.equals(execution.definition.name())
                            ? HomeChatReadRepository.RAG_MAX_TOOL_CHARS
                            : HomeChatReadRepository.DEFAULT_MAX_TOOL_CHARS;
                    String budgeted = ctx.consumeFactBudget(readResult.payload(), maxChars);
                    if (readResult.ragUnavailable()) {
                        ctx.markRagUnavailable();
                    }
                    if (!readResult.ragSources().isEmpty()) {
                        ctx.addRagSources(readResult.ragSources());
                    }
                    if (!readResult.ragUnavailable()) {
                        ctx.addDataSource(execution.definition.dataSourceLabel());
                    }
                    execution.resolveImmediate(budgeted);
                }
            } catch (TimeoutException ex) {
                execution.cancel();
                log.warn("home_chat_tool_timeout role={} tool={} timeoutMs={}",
                        ctx.roleCode(), execution.definition.name(), timeoutMs);
                execution.resolveImmediate(UNAVAILABLE_RESPONSE);
            } catch (InterruptedException ex) {
                interrupted = true;
                execution.cancel();
                Thread.currentThread().interrupt();
                execution.resolveImmediate(UNAVAILABLE_RESPONSE);
            } catch (ExecutionException ex) {
                Throwable cause = ex.getCause() == null ? ex : ex.getCause();
                log.warn("home_chat_tool_failed role={} tool={} errorType={}",
                        ctx.roleCode(), execution.definition.name(), cause.getClass().getSimpleName());
                execution.resolveImmediate(UNAVAILABLE_RESPONSE);
            } catch (RuntimeException ex) {
                log.warn("home_chat_tool_failed role={} tool={} errorType={}",
                        ctx.roleCode(), execution.definition.name(), ex.getClass().getSimpleName());
                execution.resolveImmediate(UNAVAILABLE_RESPONSE);
            }
        }

        List<ToolResponseMessage.ToolResponse> responses = new ArrayList<>(slots.size());
        for (CallSlot slot : slots) {
            String payload = slot.immediateResponse != null
                    ? slot.immediateResponse
                    : slot.sharedExecution.resolvedPayload;
            responses.add(new ToolResponseMessage.ToolResponse(
                    slot.callId,
                    slot.toolName,
                    payload == null ? UNAVAILABLE_RESPONSE : payload));
        }

        return new ToolBatchResult(List.copyOf(responses), statusSummary, executedCount);
    }

    private ScheduledExecution submitToolExecution(
            HomeChatToolContext ctx,
            HomeChatToolDefinition def,
            JsonNode args,
            Semaphore batchSemaphore) {
        try {
            Future<HomeChatReadRepository.ReadResult> future = pool.submit(() -> {
                boolean acquired = false;
                try {
                    batchSemaphore.acquire();
                    acquired = true;
                    return repository.execute(def.name(), ctx.user(), args, ctx.now(), ctx.subjectHint());
                } finally {
                    if (acquired) {
                        batchSemaphore.release();
                    }
                }
            });
            return new ScheduledExecution(def, future, null);
        } catch (RejectedExecutionException ex) {
            log.warn("home_chat_tool_pool_rejected role={} tool={}", ctx.roleCode(), def.name());
            return new ScheduledExecution(def, null, UNAVAILABLE_RESPONSE);
        }
    }

    private JsonNode parseArgs(String rawArgs) {
        if (rawArgs == null || rawArgs.isBlank()) {
            return canonicalMapper.createObjectNode();
        }
        try {
            JsonNode node = canonicalMapper.readTree(rawArgs);
            return node != null && node.isObject() ? node : canonicalMapper.createObjectNode();
        } catch (Exception ignored) {
            return canonicalMapper.createObjectNode();
        }
    }

    private String canonicalJson(JsonNode node) {
        try {
            Object treeObj = canonicalMapper.treeToValue(node, Object.class);
            return canonicalMapper.writeValueAsString(treeObj);
        } catch (Exception ignored) {
            return "{}";
        }
    }

    private static String safeLogName(String name) {
        if (name == null || name.isBlank()) {
            return "<blank>";
        }
        String clean = name.replaceAll("[^A-Za-z0-9_.-]", "_");
        return clean.length() <= 48 ? clean : clean.substring(0, 48);
    }

    private static final class ScheduledExecution {
        private final HomeChatToolDefinition definition;
        private final Future<HomeChatReadRepository.ReadResult> future;
        private String resolvedPayload;

        private ScheduledExecution(
                HomeChatToolDefinition definition,
                Future<HomeChatReadRepository.ReadResult> future,
                String immediatePayload) {
            this.definition = definition;
            this.future = future;
            this.resolvedPayload = immediatePayload;
        }

        private void resolveImmediate(String payload) {
            this.resolvedPayload = payload;
        }

        private void cancel() {
            if (future != null) {
                future.cancel(true);
            }
        }
    }

    private record CallSlot(
            String callId,
            String toolName,
            String immediateResponse,
            ScheduledExecution sharedExecution) {

        private static CallSlot immediate(String callId, String toolName, String response) {
            return new CallSlot(callId, toolName, response, null);
        }

        private static CallSlot shared(String callId, String toolName, ScheduledExecution execution) {
            return new CallSlot(callId, toolName, null, execution);
        }
    }

    public record ToolBatchResult(
            List<ToolResponseMessage.ToolResponse> responses,
            String statusSummary,
            int executedCount) {
        public ToolBatchResult {
            responses = List.copyOf(responses == null ? List.of() : responses);
        }
    }
}
