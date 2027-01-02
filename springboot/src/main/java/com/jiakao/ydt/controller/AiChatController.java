package com.jiakao.ydt.controller;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.ai.chatagent.HomeChatAgentProperties;
import com.jiakao.ydt.ai.chatagent.HomeChatAgentService;
import com.jiakao.ydt.ai.chatagent.HomeChatSuggestionService;
import com.jiakao.ydt.ai.chatagent.HomeChatToolCatalog;
import com.jiakao.ydt.ai.history.AiConversationChatService;
import com.jiakao.ydt.ai.history.AiConversationStore;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRateLimitProperties;
import com.jiakao.ydt.dto.AiChatRequest;
import com.jiakao.ydt.dto.AiChatResponse;
import com.jiakao.ydt.dto.AiChatStreamResult;
import com.jiakao.ydt.dto.AiSuggestionsResponse;
import com.jiakao.ydt.observability.TraceMdcSupport;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.service.OpenAiChatService;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Semaphore;

/**
 * AI 对话（游客可使用公开知识；登录后按角色隔离数据边界）
 */
@RestController
@RequestMapping("/ai")
public class AiChatController {

    private static final Logger log = LoggerFactory.getLogger(AiChatController.class);
    private static final long STREAM_TIMEOUT_MILLIS = 120_000L;
    private static final long STREAM_HEARTBEAT_INTERVAL_SECONDS = 15L;
    private static final int STREAM_EXECUTOR_POOL_SIZE = 16;
    private static final int STREAM_EXECUTOR_QUEUE_CAPACITY = 32;
    private static final int STREAM_ADMISSION_CAPACITY = 16;
    private static final String GENERIC_STREAM_ERROR = "AI 服务暂时不可用，请稍后重试";
    private static final Set<String> SAFE_STREAM_BUSINESS_MESSAGES = Set.of(
            "保存失败",
            "会话消息保存失败",
            "会话保存失败",
            "会话消息幂等状态未完成，请重试",
            "AI 流式响应未完成",
            "AI 服务调用被中断，请稍后重试",
            "AI 服务调用失败，请稍后重试",
            "AI 服务暂时不可用，请稍后重试",
            "角色 Agent 执行超时");

    private final OpenAiChatService openAiChatService;
    private final AiConversationChatService conversationChatService;
    private final AiRequestGuard requestGuard;
    private final HomeChatAgentService homeChatAgentService;
    private final HomeChatAgentProperties homeChatAgentProperties;
    private final HomeChatSuggestionService homeChatSuggestionService;
    private final AiConversationStore conversationStore;
    private final ScheduledExecutorService heartbeatExecutor;
    private final ExecutorService streamExecutor;
    private final boolean ownsHeartbeatExecutor;
    private final boolean ownsStreamExecutor;
    private final Semaphore streamAdmission = new Semaphore(STREAM_ADMISSION_CAPACITY);

    @Autowired
    public AiChatController(
            OpenAiChatService openAiChatService,
            AiConversationChatService conversationChatService,
            AiRequestGuard requestGuard,
            ObjectProvider<HomeChatAgentService> homeChatAgentServiceProvider,
            ObjectProvider<HomeChatAgentProperties> homeChatAgentPropertiesProvider,
            ObjectProvider<HomeChatSuggestionService> homeChatSuggestionServiceProvider,
            ObjectProvider<AiConversationStore> conversationStoreProvider) {
        this(openAiChatService, conversationChatService, requestGuard,
                homeChatAgentServiceProvider == null ? null : homeChatAgentServiceProvider.getIfAvailable(),
                homeChatAgentPropertiesProvider == null ? null : homeChatAgentPropertiesProvider.getIfAvailable(),
                homeChatSuggestionServiceProvider == null ? null : homeChatSuggestionServiceProvider.getIfAvailable(),
                conversationStoreProvider == null ? null : conversationStoreProvider.getIfAvailable(),
                newHeartbeatExecutor(), newStreamExecutor(), true, true);
    }

    public AiChatController(
            OpenAiChatService openAiChatService,
            AiConversationChatService conversationChatService,
            AiRequestGuard requestGuard) {
        this(openAiChatService, conversationChatService, requestGuard,
                null, null, null, null, newHeartbeatExecutor(), newStreamExecutor(), true, true);
    }

    AiChatController(
            OpenAiChatService openAiChatService,
            AiConversationChatService conversationChatService,
            AiRequestGuard requestGuard,
            ScheduledExecutorService heartbeatExecutor) {
        this(openAiChatService, conversationChatService, requestGuard,
                null, null, null, null, heartbeatExecutor, newStreamExecutor(), false, true);
    }

    AiChatController(
            OpenAiChatService openAiChatService,
            AiConversationChatService conversationChatService,
            AiRequestGuard requestGuard,
            HomeChatAgentService homeChatAgentService,
            HomeChatAgentProperties homeChatAgentProperties,
            ScheduledExecutorService heartbeatExecutor) {
        this(openAiChatService, conversationChatService, requestGuard,
                homeChatAgentService, homeChatAgentProperties, null, null,
                heartbeatExecutor, newStreamExecutor(), false, true);
    }

    AiChatController(
            OpenAiChatService openAiChatService,
            AiConversationChatService conversationChatService,
            AiRequestGuard requestGuard,
            HomeChatAgentService homeChatAgentService,
            HomeChatAgentProperties homeChatAgentProperties,
            HomeChatSuggestionService homeChatSuggestionService,
            AiConversationStore conversationStore,
            ScheduledExecutorService heartbeatExecutor) {
        this(openAiChatService, conversationChatService, requestGuard,
                homeChatAgentService, homeChatAgentProperties, homeChatSuggestionService, conversationStore,
                heartbeatExecutor, newStreamExecutor(), false, true);
    }

    AiChatController(
            OpenAiChatService openAiChatService,
            AiConversationChatService conversationChatService,
            AiRequestGuard requestGuard,
            ScheduledExecutorService heartbeatExecutor,
            ExecutorService streamExecutor) {
        this(openAiChatService, conversationChatService, requestGuard,
                null, null, null, null, heartbeatExecutor, streamExecutor, false, false);
    }

    private AiChatController(
            OpenAiChatService openAiChatService,
            AiConversationChatService conversationChatService,
            AiRequestGuard requestGuard,
            HomeChatAgentService homeChatAgentService,
            HomeChatAgentProperties homeChatAgentProperties,
            HomeChatSuggestionService homeChatSuggestionService,
            AiConversationStore conversationStore,
            ScheduledExecutorService heartbeatExecutor,
            ExecutorService streamExecutor,
            boolean ownsHeartbeatExecutor,
            boolean ownsStreamExecutor) {
        this.openAiChatService = openAiChatService;
        this.conversationChatService = conversationChatService;
        this.requestGuard = requestGuard;
        this.homeChatAgentService = homeChatAgentService;
        this.homeChatAgentProperties = homeChatAgentProperties;
        this.homeChatSuggestionService = homeChatSuggestionService;
        this.conversationStore = conversationStore;
        this.heartbeatExecutor = heartbeatExecutor;
        this.streamExecutor = streamExecutor;
        this.ownsHeartbeatExecutor = ownsHeartbeatExecutor;
        this.ownsStreamExecutor = ownsStreamExecutor;
    }

    public AiChatController(OpenAiChatService openAiChatService, AiRequestGuard requestGuard) {
        this(openAiChatService, null, requestGuard,
                null, null, null, null, newHeartbeatExecutor(), newStreamExecutor(), true, true);
    }

    private boolean useHomeChatAgent() {
        return homeChatAgentService != null
                && homeChatAgentProperties != null
                && homeChatAgentProperties.isAgentEnabled();
    }

    /**
     * Keeps lightweight unit-test construction source-compatible with the old controller contract.
     */
    public AiChatController(OpenAiChatService openAiChatService) {
        this(openAiChatService, new AiRequestGuard(new AiRateLimitProperties()));
    }

    private static ScheduledExecutorService newHeartbeatExecutor() {
        return Executors.newScheduledThreadPool(4, runnable -> {
            Thread thread = new Thread(runnable, "ai-sse-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
    }

    private static ExecutorService newStreamExecutor() {
        return new ThreadPoolExecutor(
                STREAM_EXECUTOR_POOL_SIZE,
                STREAM_EXECUTOR_POOL_SIZE,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(STREAM_EXECUTOR_QUEUE_CAPACITY),
                runnable -> {
                    Thread thread = new Thread(runnable, "ai-sse-stream");
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    @PreDestroy
    public void destroy() {
        if (ownsHeartbeatExecutor) {
            heartbeatExecutor.shutdownNow();
        }
        if (ownsStreamExecutor) {
            streamExecutor.shutdownNow();
        }
    }

    @GetMapping("/chat/suggestions/initial")
    public R<AiSuggestionsResponse> initialSuggestions(HttpServletRequest servletRequest) {
        SecurityUser user = SecurityUtils.currentUser();
        if (user == null) {
            requestGuard.checkSuggestions(null, servletRequest == null ? null : servletRequest.getRemoteAddr());
        } else {
            requestGuard.checkSuggestions(user, null);
        }
        AiSuggestionsResponse response = homeChatSuggestionService == null
                ? HomeChatSuggestionService.staticInitialSuggestions(user)
                : homeChatSuggestionService.initialSuggestions(user);
        return R.ok(response);
    }

    @PostMapping("/chat")
    public R<AiChatResponse> chat(
            @Valid @RequestBody AiChatRequest req,
            HttpServletRequest servletRequest) {
        SecurityUser user = SecurityUtils.currentUser();
        if (user == null) {
            requestGuard.checkChat(null, req, servletRequest == null ? null : servletRequest.getRemoteAddr());
        } else {
            requestGuard.checkChat(user, req);
        }
        boolean agentEnabled = useHomeChatAgent();
        AiChatResponse response;
        if (user == null || conversationChatService == null) {
            response = agentEnabled
                    ? homeChatAgentService.chat(user, req)
                    : openAiChatService.chat(user, req);
        } else {
            response = conversationChatService.chat(user, req);
        }
        if (agentEnabled && shouldGenerateFollowUps(response)) {
            synchronized (response) {
                if (response.getSuggestions() == null || response.getSuggestions().isEmpty()) {
                    try {
                        List<String> suggestions = homeChatSuggestionService.generateFollowUps(
                                user, req.getMessage(), response.getReply(), response.getDataSources());
                        if (suggestions != null && !suggestions.isEmpty()) {
                            response.setSuggestions(suggestions);
                            persistSuggestionsBestEffort(user, response, suggestions);
                        }
                    } catch (Throwable error) {
                        logStreamFailure("ai_chat_suggestions_failed", error);
                    }
                }
            }
        }
        return R.ok(response);
    }

    /** Keeps direct unit-test callers source-compatible with the controller API. */
    public R<AiChatResponse> chat(AiChatRequest req) {
        return chat(req, null);
    }

    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(
            @Valid @RequestBody AiChatRequest req,
            HttpServletRequest servletRequest) {
        SecurityUser user = SecurityUtils.currentUser();
        if (user == null) {
            requestGuard.checkChat(null, req, servletRequest == null ? null : servletRequest.getRemoteAddr());
        } else {
            requestGuard.checkChat(user, req);
        }

        SseEmitter emitter = createEmitter();
        StreamLifecycle lifecycle = new StreamLifecycle();
        emitter.onCompletion(lifecycle::onEmitterTerminated);
        emitter.onTimeout(lifecycle::onEmitterTerminated);
        emitter.onError(error -> lifecycle.onEmitterTerminated());
        Map<String, String> requestContext = MDC.getCopyOfContextMap();
        try {
            if (!streamAdmission.tryAcquire()) {
                lifecycle.failStartup(emitter, "AI 服务暂时繁忙，请稍后重试");
                return emitter;
            }
            lifecycle.setAdmission(streamAdmission);
            ScheduledFuture<?> heartbeat = heartbeatExecutor.scheduleAtFixedRate(
                    () -> sendHeartbeat(emitter, lifecycle),
                    STREAM_HEARTBEAT_INTERVAL_SECONDS,
                    STREAM_HEARTBEAT_INTERVAL_SECONDS,
                    TimeUnit.SECONDS);
            lifecycle.setHeartbeat(heartbeat);
            Future<?> streamFuture = streamExecutor.submit(TraceMdcSupport.wrap(() -> runStreamTask(
                    user, req, emitter, lifecycle, requestContext)));
            lifecycle.setFuture(streamFuture);
        } catch (Throwable error) {
            logStreamFailure("ai_sse_stream_start_failed", error);
            lifecycle.failStartup(emitter, streamErrorMessage(error));
        }
        return emitter;
    }

    SseEmitter createEmitter() {
        return new SseEmitter(STREAM_TIMEOUT_MILLIS);
    }

    private void runStreamTask(
            SecurityUser user,
            AiChatRequest req,
            SseEmitter emitter,
            StreamLifecycle lifecycle,
            Map<String, String> requestContext) {
        lifecycle.markRunning();
        if (requestContext == null || requestContext.isEmpty()) {
            MDC.clear();
        } else {
            MDC.setContextMap(requestContext);
        }
        try {
            streamAsync(user, req, emitter, lifecycle);
        } catch (Throwable error) {
            logStreamFailure("ai_sse_stream_uncaught", error);
            emitFailure(emitter, req, lifecycle, new StreamProgress(), error);
        } finally {
            try {
                lifecycle.finish();
            } finally {
                MDC.clear();
            }
        }
    }

    /** Keeps reflection-based unit tests for the original private seam source-compatible. */
    private void streamAsync(SecurityUser user, AiChatRequest req, SseEmitter emitter) {
        streamAsync(user, req, emitter, new StreamLifecycle());
    }

    private void streamAsync(
            SecurityUser user,
            AiChatRequest req,
            SseEmitter emitter,
            StreamLifecycle lifecycle) {
        StreamProgress progress = new StreamProgress();
        try {
            AiChatStreamResult result;
            boolean agentEnabled = useHomeChatAgent();
            if (user == null || conversationChatService == null) {
                if (agentEnabled) {
                    result = homeChatAgentService.streamResult(
                            user,
                            req,
                            status -> emitStatus(emitter, lifecycle, status),
                            delta -> lifecycle.sendEvent(emitter, "delta", Map.of("content", delta)));
                } else {
                    result = openAiChatService.streamResult(
                            user,
                            req,
                            delta -> lifecycle.sendEvent(emitter, "delta", Map.of("content", delta)));
                }
            } else if (agentEnabled) {
                result = conversationChatService.streamResult(
                        user,
                        req,
                        conversationId -> lifecycle.sendEvent(
                                emitter, "start", Map.of("conversationId", conversationId)),
                        status -> emitStatus(emitter, lifecycle, status),
                        delta -> lifecycle.sendEvent(emitter, "delta", Map.of("content", delta)),
                        response -> sendContentComplete(emitter, lifecycle, progress, response));
            } else {
                result = conversationChatService.streamResult(
                        user,
                        req,
                        conversationId -> lifecycle.sendEvent(
                                emitter, "start", Map.of("conversationId", conversationId)),
                        delta -> lifecycle.sendEvent(emitter, "delta", Map.of("content", delta)),
                        response -> sendContentComplete(emitter, lifecycle, progress, response));
            }
            if (!result.complete()) {
                progress.partialResponse = result.response();
                lifecycle.sendEvent(emitter, "partial", result.response());
                progress.contentTerminalSent = true;
            } else if (user == null || conversationChatService == null) {
                sendContentComplete(emitter, lifecycle, progress, result.response());
                if (agentEnabled) {
                    emitFollowUpSuggestionsSafely(user, req, result.response(), emitter, lifecycle);
                }
            } else {
                if (!lifecycle.contentCompleteSent()) {
                    sendContentComplete(emitter, lifecycle, progress, result.response());
                }
                lifecycle.sendEvent(emitter, "persisted", result.response());
                if (agentEnabled) {
                    emitFollowUpSuggestionsSafely(user, req, result.response(), emitter, lifecycle);
                }
            }
        } catch (ClientDisconnectedException ignored) {
            lifecycle.onEmitterTerminated();
        } catch (Throwable error) {
            logStreamFailure("ai_sse_stream_failed", error);
            emitFailure(emitter, req, lifecycle, progress, error);
        } finally {
            lifecycle.completeEmitter(emitter);
        }
    }

    private void emitStatus(SseEmitter emitter, StreamLifecycle lifecycle, String status) {
        if (status != null && !status.isBlank()) {
            lifecycle.sendEvent(emitter, "status", Map.of("message", status));
        }
    }

    private boolean shouldGenerateFollowUps(AiChatResponse response) {
        return homeChatSuggestionService != null
                && response != null
                && !response.isRetryable()
                && !HomeChatToolCatalog.ROLE_UNKNOWN.equals(response.getRoleCode())
                && !"policy".equals(response.getModel())
                && !"history".equals(response.getModel());
    }

    private void emitFollowUpSuggestionsSafely(
            SecurityUser user,
            AiChatRequest req,
            AiChatResponse response,
            SseEmitter emitter,
            StreamLifecycle lifecycle) {
        if (homeChatSuggestionService == null || response == null) {
            return;
        }
        List<String> existing = response.getSuggestions();
        if (existing != null && !existing.isEmpty()) {
            sendSuggestionsEvent(req, response, existing, emitter, lifecycle);
            return;
        }
        if (!shouldGenerateFollowUps(response)) {
            return;
        }
        if (user == null && lifecycle.isClientTerminated()) {
            return;
        }
        List<String> suggestions;
        boolean newlyGenerated = false;
        synchronized (response) {
            List<String> current = response.getSuggestions();
            if (current != null && !current.isEmpty()) {
                suggestions = current;
            } else {
                try {
                    suggestions = homeChatSuggestionService.generateFollowUps(
                            user, req.getMessage(), response.getReply(), response.getDataSources());
                } catch (Throwable error) {
                    logStreamFailure("ai_sse_suggestions_generate_failed", error);
                    return;
                }
                if (suggestions != null && !suggestions.isEmpty()) {
                    response.setSuggestions(suggestions);
                    newlyGenerated = true;
                }
            }
        }
        if (suggestions == null || suggestions.isEmpty()) {
            return;
        }
        sendSuggestionsEvent(req, response, suggestions, emitter, lifecycle);
        if (newlyGenerated) {
            persistSuggestionsBestEffort(user, response, suggestions);
        }
    }

    private void sendSuggestionsEvent(
            AiChatRequest req,
            AiChatResponse response,
            List<String> suggestions,
            SseEmitter emitter,
            StreamLifecycle lifecycle) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            String turnId = response.getTurnId() == null ? req.getTurnId() : response.getTurnId();
            if (turnId != null) {
                payload.put("turnId", turnId);
            }
            if (response.getConversationId() != null) {
                payload.put("conversationId", response.getConversationId());
            }
            if (response.getAssistantMessageId() != null) {
                payload.put("assistantMessageId", response.getAssistantMessageId());
            }
            payload.put("suggestions", suggestions);
            lifecycle.sendEvent(emitter, "suggestions", payload);
        } catch (ClientDisconnectedException ignored) {
            lifecycle.onEmitterTerminated();
        } catch (Throwable error) {
            logStreamFailure("ai_sse_suggestions_send_failed", error);
        }
    }

    private void persistSuggestionsBestEffort(
            SecurityUser user,
            AiChatResponse response,
            List<String> suggestions) {
        if (user == null || conversationStore == null
                || response.getConversationId() == null || response.getAssistantMessageId() == null) {
            return;
        }
        try {
            conversationStore.updateAssistantSuggestions(
                    user, response.getConversationId(), response.getAssistantMessageId(), suggestions);
        } catch (Throwable error) {
            logStreamFailure("ai_sse_suggestions_persist_failed", error);
        }
    }

    private void sendContentComplete(
            SseEmitter emitter,
            StreamLifecycle lifecycle,
            StreamProgress progress,
            AiChatResponse response) {
        progress.completedResponse = response;
        lifecycle.sendContentComplete(emitter, response);
        progress.contentTerminalSent = true;
    }

    private void emitFailure(
            SseEmitter emitter,
            AiChatRequest req,
            StreamLifecycle lifecycle,
            StreamProgress progress,
            Throwable error) {
        try {
            if (lifecycle.contentCompleteSent()) {
                AiChatResponse response = progress.completedResponse;
                lifecycle.sendEvent(emitter, "persist_error", Map.of(
                        "turnId", response == null ? req.getTurnId() : response.getTurnId(),
                        "message", streamErrorMessage(error)));
            } else if (progress.partialResponse != null && !progress.contentTerminalSent) {
                lifecycle.sendEvent(emitter, "partial", progress.partialResponse);
                progress.contentTerminalSent = true;
            } else if (!progress.contentTerminalSent) {
                lifecycle.sendEvent(emitter, "error", Map.of("message", streamErrorMessage(error)));
                progress.contentTerminalSent = true;
            }
        } catch (ClientDisconnectedException ignored) {
            lifecycle.onEmitterTerminated();
        } finally {
            lifecycle.completeEmitter(emitter);
        }
    }

    /**
     * Compatibility seam for direct unit tests. Production stream writes use the request lifecycle lock.
     */
    private void sendEvent(SseEmitter emitter, String name, Object data) {
        new StreamLifecycle().sendEvent(emitter, name, data);
    }

    private void sendHeartbeat(SseEmitter emitter, StreamLifecycle lifecycle) {
        try {
            lifecycle.sendHeartbeat(emitter);
        } catch (ClientDisconnectedException ignored) {
            lifecycle.onEmitterTerminated();
            lifecycle.completeEmitter(emitter);
        } catch (Throwable error) {
            logStreamFailure("ai_sse_heartbeat_failed", error);
            lifecycle.onEmitterTerminated();
            lifecycle.completeEmitter(emitter);
        }
    }

    private String streamErrorMessage(Throwable error) {
        if (error instanceof BusinessException businessException
                && SAFE_STREAM_BUSINESS_MESSAGES.contains(businessException.getMessage())) {
            return businessException.getMessage();
        }
        return GENERIC_STREAM_ERROR;
    }

    private void logStreamFailure(String event, Throwable error) {
        String errorType = error == null ? "unknown" : error.getClass().getName();
        Throwable root = error;
        int depth = 0;
        while (root != null && root.getCause() != null && root.getCause() != root && depth < 16) {
            root = root.getCause();
            depth++;
        }
        String rootType = root == null ? errorType : root.getClass().getName();
        log.warn("{} errorType={} rootCauseType={}", event, errorType, rootType);
    }

    private static final class StreamProgress {
        private AiChatResponse completedResponse;
        private AiChatResponse partialResponse;
        private boolean contentTerminalSent;
    }

    private static final class ClientDisconnectedException extends RuntimeException {
        private ClientDisconnectedException(Exception cause) {
            super(cause);
        }
    }

    private static final class StreamLifecycle {
        private final Object lock = new Object();
        private ScheduledFuture<?> heartbeat;
        private Future<?> streamFuture;
        private Thread runningThread;
        private boolean contentCompleteSent;
        private boolean clientTerminated;
        private boolean emitterCompleted;
        private boolean cancelProvider;
        private boolean heartbeatCancelled;
        private boolean admissionReleased;
        private Semaphore admission;

        private void setHeartbeat(ScheduledFuture<?> heartbeat) {
            synchronized (lock) {
                this.heartbeat = heartbeat;
                if (clientTerminated || emitterCompleted) {
                    cancelHeartbeatLocked();
                }
            }
        }

        private void setFuture(Future<?> streamFuture) {
            synchronized (lock) {
                this.streamFuture = streamFuture;
                if (cancelProvider) {
                    cancelStreamFutureLocked();
                }
            }
        }

        private void setAdmission(Semaphore admission) {
            synchronized (lock) {
                this.admission = admission;
            }
        }

        private void markRunning() {
            synchronized (lock) {
                runningThread = Thread.currentThread();
            }
        }

        private void sendEvent(SseEmitter emitter, String name, Object data) {
            synchronized (lock) {
                ensureWritableLocked();
                try {
                    emitter.send(SseEmitter.event().name(name).data(data));
                } catch (IOException | IllegalStateException error) {
                    markClientTerminatedLocked();
                    throw new ClientDisconnectedException(error);
                }
            }
        }

        private void sendContentComplete(SseEmitter emitter, AiChatResponse response) {
            synchronized (lock) {
                ensureWritableLocked();
                try {
                    emitter.send(SseEmitter.event().name("complete").data(response));
                    contentCompleteSent = true;
                } catch (IOException | IllegalStateException error) {
                    markClientTerminatedLocked();
                    throw new ClientDisconnectedException(error);
                }
            }
        }

        private void sendHeartbeat(SseEmitter emitter) {
            synchronized (lock) {
                ensureWritableLocked();
                try {
                    emitter.send(SseEmitter.event().comment("keep-alive"));
                } catch (IOException | IllegalStateException error) {
                    markClientTerminatedLocked();
                    throw new ClientDisconnectedException(error);
                }
            }
        }

        private boolean contentCompleteSent() {
            synchronized (lock) {
                return contentCompleteSent;
            }
        }

        private boolean isClientTerminated() {
            synchronized (lock) {
                return clientTerminated;
            }
        }

        private void onEmitterTerminated() {
            synchronized (lock) {
                if (emitterCompleted) {
                    return;
                }
                markClientTerminatedLocked();
            }
        }

        private void failStartup(SseEmitter emitter, String message) {
            try {
                sendEvent(emitter, "error", Map.of("message", message));
            } catch (ClientDisconnectedException ignored) {
                onEmitterTerminated();
            } finally {
                completeEmitter(emitter);
                finish();
            }
        }

        private void completeEmitter(SseEmitter emitter) {
            synchronized (lock) {
                if (emitterCompleted) {
                    return;
                }
                emitterCompleted = true;
                cancelHeartbeatLocked();
                try {
                    emitter.complete();
                } catch (RuntimeException ignored) {
                    // The emitter is already terminal. The lifecycle state is still closed exactly once.
                }
            }
        }

        private void finish() {
            synchronized (lock) {
                cancelHeartbeatLocked();
                if (runningThread == Thread.currentThread()) {
                    runningThread = null;
                }
                releaseAdmissionLocked();
            }
        }

        private void releaseAdmissionLocked() {
            if (!admissionReleased && admission != null) {
                admissionReleased = true;
                admission.release();
                admission = null;
            }
        }

        private void ensureWritableLocked() {
            if (clientTerminated || emitterCompleted) {
                throw new ClientDisconnectedException(new IllegalStateException("SSE emitter is no longer writable"));
            }
        }

        private void markClientTerminatedLocked() {
            clientTerminated = true;
            cancelHeartbeatLocked();
            releaseAdmissionLocked();
            if (!contentCompleteSent) {
                cancelProvider = true;
                cancelStreamFutureLocked();
            }
        }

        private void cancelHeartbeatLocked() {
            if (!heartbeatCancelled && heartbeat != null) {
                heartbeatCancelled = true;
                heartbeat.cancel(false);
            }
        }

        private void cancelStreamFutureLocked() {
            if (streamFuture != null && runningThread != Thread.currentThread()) {
                streamFuture.cancel(true);
            }
        }
    }
}
