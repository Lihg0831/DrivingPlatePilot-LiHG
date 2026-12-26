package com.jiakao.ydt.ai.history;

import com.jiakao.ydt.ai.chatagent.HomeChatAgentProperties;
import com.jiakao.ydt.ai.chatagent.HomeChatAgentService;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.AiChatRequest;
import com.jiakao.ydt.dto.AiChatResponse;
import com.jiakao.ydt.dto.AiChatStreamResult;
import com.jiakao.ydt.entity.BizAiConversation;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.OpenAiChatService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Consumer;

@Service
public class AiConversationChatService {

    private final OpenAiChatService chatService;
    private final AiConversationService conversationService;
    private final AiConversationStore store;
    private final HomeChatAgentService homeChatAgentService;
    private final HomeChatAgentProperties homeChatAgentProperties;
    private final ConcurrentMap<String, CompletableFuture<FlightOutcome>> inFlight = new ConcurrentHashMap<>();

    @Autowired
    public AiConversationChatService(
            OpenAiChatService chatService,
            AiConversationService conversationService,
            AiConversationStore store,
            ObjectProvider<HomeChatAgentService> homeChatAgentServiceProvider,
            ObjectProvider<HomeChatAgentProperties> homeChatAgentPropertiesProvider) {
        this(chatService, conversationService, store,
                homeChatAgentServiceProvider == null ? null : homeChatAgentServiceProvider.getIfAvailable(),
                homeChatAgentPropertiesProvider == null ? null : homeChatAgentPropertiesProvider.getIfAvailable());
    }

    public AiConversationChatService(
            OpenAiChatService chatService,
            AiConversationService conversationService,
            AiConversationStore store) {
        this(chatService, conversationService, store, (HomeChatAgentService) null, (HomeChatAgentProperties) null);
    }

    public AiConversationChatService(
            OpenAiChatService chatService,
            AiConversationService conversationService,
            AiConversationStore store,
            HomeChatAgentService homeChatAgentService,
            HomeChatAgentProperties homeChatAgentProperties) {
        this.chatService = Objects.requireNonNull(chatService, "chatService");
        this.conversationService = Objects.requireNonNull(conversationService, "conversationService");
        this.store = Objects.requireNonNull(store, "store");
        this.homeChatAgentService = homeChatAgentService;
        this.homeChatAgentProperties = homeChatAgentProperties;
    }

    private boolean useHomeChatAgent() {
        return homeChatAgentService != null
                && homeChatAgentProperties != null
                && homeChatAgentProperties.isAgentEnabled();
    }

    public AiChatResponse chat(SecurityUser user, AiChatRequest incoming) {
        if (user == null || incoming == null) {
            throw new BusinessException("用户身份或请求无效");
        }

        Long conversationId = incoming.getConversationId();
        String turnId = logicalTurnId(incoming.getTurnId());
        String flightKey = flightKey(user, conversationId, turnId);
        CompletableFuture<FlightOutcome> createdFlight = new CompletableFuture<>();
        CompletableFuture<FlightOutcome> flight = inFlight.putIfAbsent(flightKey, createdFlight);
        if (flight != null) {
            return responseForChat(await(flight));
        }
        String resolvedFlightKey = null;
        try {
            if (conversationId == null) {
                AiConversationStore.CompletedTurn completed = store.completedTurn(user, turnId);
                if (completed != null) {
                    resolvedFlightKey = registerResolvedConversationFlight(
                            user, completed.conversationId(), turnId, createdFlight);
                    FlightOutcome recovered = FlightOutcome.complete(responseFromPersisted(
                            completed.exchange(), completed.conversationId(), turnId));
                    createdFlight.complete(recovered);
                    return responseForChat(recovered);
                }
            }
            conversationId = ensureConversationId(user, conversationId);
            if (incoming.getConversationId() == null) {
                resolvedFlightKey = registerResolvedConversationFlight(
                        user, conversationId, turnId, createdFlight);
            }
            FlightOutcome result = chatLeader(user, incoming, conversationId, turnId);
            createdFlight.complete(result);
            return responseForChat(result);
        } catch (Throwable error) {
            createdFlight.completeExceptionally(error);
            throw error;
        } finally {
            inFlight.remove(flightKey, createdFlight);
            if (resolvedFlightKey != null) {
                inFlight.remove(resolvedFlightKey, createdFlight);
            }
        }
    }

    private FlightOutcome chatLeader(
            SecurityUser user, AiChatRequest incoming, Long conversationId, String turnId) {
        AiConversationStore.PersistedExchange completed = store.completedExchange(user, conversationId, turnId);
        if (completed != null) {
            return FlightOutcome.complete(responseFromPersisted(completed, conversationId, turnId));
        }

        AiChatRequest trusted = new AiChatRequest();
        trusted.setConversationId(conversationId);
        trusted.setMessage(incoming.getMessage());
        trusted.setSubject(incoming.getSubject());
        trusted.setTurnId(turnId);
        trusted.setHistory(conversationService.historyForPrompt(user, conversationId));

        AiChatResponse response = useHomeChatAgent()
                ? homeChatAgentService.chat(user, trusted)
                : chatService.chat(user, trusted);
        if (response.getTurnId() == null || response.getTurnId().isBlank()) {
            response.setTurnId(turnId);
        }
        response.setConversationId(conversationId);
        try {
            AiConversationStore.PersistedExchange saved = store.appendExchange(
                    user, conversationId, turnId, incoming.getMessage(), response);
            applyPersistedMetadata(response, saved);
            return FlightOutcome.complete(response);
        } catch (RuntimeException persistenceFailure) {
            return FlightOutcome.persistenceFailure(response, persistenceFailure);
        }
    }

    /**
     * Streams an authenticated exchange and persists it only after the
     * provider has returned a complete reply.
     */
    public AiChatResponse stream(
            SecurityUser user,
            AiChatRequest incoming,
            Consumer<Long> onConversationId,
            Consumer<String> onDelta) {
        AiChatStreamResult result = streamResult(user, incoming, onConversationId, onDelta, null);
        if (!result.complete()) {
            throw new BusinessException("AI 流式响应未完成");
        }
        return result.response();
    }

    public AiChatStreamResult streamResult(
            SecurityUser user,
            AiChatRequest incoming,
            Consumer<Long> onConversationId,
            Consumer<String> onDelta,
            Consumer<AiChatResponse> onContentComplete) {
        return streamResult(user, incoming, onConversationId, null, onDelta, onContentComplete);
    }

    public AiChatStreamResult streamResult(
            SecurityUser user,
            AiChatRequest incoming,
            Consumer<Long> onConversationId,
            Consumer<String> onStatus,
            Consumer<String> onDelta,
            Consumer<AiChatResponse> onContentComplete) {
        if (user == null || incoming == null) {
            throw new BusinessException("用户身份或请求无效");
        }

        Long conversationId = incoming.getConversationId();
        String turnId = logicalTurnId(incoming.getTurnId());
        String flightKey = flightKey(user, conversationId, turnId);
        CompletableFuture<FlightOutcome> createdFlight = new CompletableFuture<>();
        CompletableFuture<FlightOutcome> flight = inFlight.putIfAbsent(flightKey, createdFlight);
        if (flight != null) {
            return replayFlight(await(flight), onConversationId, onContentComplete);
        }
        String resolvedFlightKey = null;
        try {
            if (conversationId == null) {
                AiConversationStore.CompletedTurn completed = store.completedTurn(user, turnId);
                if (completed != null) {
                    resolvedFlightKey = registerResolvedConversationFlight(
                            user, completed.conversationId(), turnId, createdFlight);
                    AiChatResponse response = responseFromPersisted(
                            completed.exchange(), completed.conversationId(), turnId);
                    if (onConversationId != null) {
                        onConversationId.accept(completed.conversationId());
                    }
                    RuntimeException callbackFailure = invokeContentComplete(onContentComplete, response);
                    if (callbackFailure != null) {
                        createdFlight.completeExceptionally(callbackFailure);
                        throw callbackFailure;
                    }
                    FlightOutcome recovered = FlightOutcome.complete(response);
                    createdFlight.complete(recovered);
                    return new AiChatStreamResult(response, true);
                }
            }
            conversationId = ensureConversationId(user, conversationId);
            if (incoming.getConversationId() == null) {
                resolvedFlightKey = registerResolvedConversationFlight(
                        user, conversationId, turnId, createdFlight);
            }
            FlightOutcome result = streamLeader(user, incoming, conversationId, turnId,
                    onConversationId, onStatus, onDelta, onContentComplete);
            createdFlight.complete(result);
            return leaderStreamResult(result);
        } catch (Throwable error) {
            createdFlight.completeExceptionally(error);
            throw error;
        } finally {
            inFlight.remove(flightKey, createdFlight);
            if (resolvedFlightKey != null) {
                inFlight.remove(resolvedFlightKey, createdFlight);
            }
        }
    }

    private FlightOutcome streamLeader(
            SecurityUser user, AiChatRequest incoming, Long conversationId, String turnId,
            Consumer<Long> onConversationId, Consumer<String> onStatus, Consumer<String> onDelta,
            Consumer<AiChatResponse> onContentComplete) {
        AiConversationStore.PersistedExchange completed = store.completedExchange(user, conversationId, turnId);
        if (completed != null) {
            AiChatResponse reused = responseFromPersisted(completed, conversationId, turnId);
            if (onConversationId != null) {
                onConversationId.accept(conversationId);
            }
            RuntimeException callbackFailure = invokeContentComplete(onContentComplete, reused);
            return FlightOutcome.complete(reused, callbackFailure);
        }
        if (onConversationId != null) {
            onConversationId.accept(conversationId);
        }

        AiChatRequest trusted = new AiChatRequest();
        trusted.setConversationId(conversationId);
        trusted.setMessage(incoming.getMessage());
        trusted.setSubject(incoming.getSubject());
        trusted.setTurnId(turnId);
        trusted.setHistory(conversationService.historyForPrompt(user, conversationId));

        Consumer<String> safeDelta = onDelta == null ? ignored -> {
        } : onDelta;
        AiChatStreamResult result = useHomeChatAgent()
                ? homeChatAgentService.streamResult(user, trusted, onStatus, safeDelta)
                : chatService.streamResult(user, trusted, safeDelta);
        if (!result.complete()) {
            normalizeResponse(result.response(), conversationId, turnId);
            return FlightOutcome.partial(result.response());
        }
        AiChatResponse response = result.response();
        normalizeResponse(response, conversationId, turnId);
        RuntimeException callbackFailure = invokeContentComplete(onContentComplete, response);
        if (callbackFailure != null) {
            return FlightOutcome.complete(response, callbackFailure);
        }
        try {
            AiConversationStore.PersistedExchange saved = store.appendExchange(
                    user, conversationId, turnId, incoming.getMessage(), response);
            applyPersistedMetadata(response, saved);
            return FlightOutcome.complete(response, callbackFailure);
        } catch (RuntimeException persistenceFailure) {
            return FlightOutcome.persistenceFailure(response, persistenceFailure, callbackFailure);
        }
    }

    private AiChatResponse responseForChat(FlightOutcome outcome) {
        if (outcome.persistenceFailure() != null) {
            throw outcome.persistenceFailure();
        }
        return outcome.response();
    }

    private AiChatStreamResult leaderStreamResult(FlightOutcome outcome) {
        if (!outcome.complete()) {
            return new AiChatStreamResult(outcome.response(), false);
        }
        RuntimeException failure = outcome.persistenceFailure() != null
                ? outcome.persistenceFailure()
                : outcome.callbackFailure();
        if (failure != null) {
            throw failure;
        }
        return new AiChatStreamResult(outcome.response(), true);
    }

    private AiChatStreamResult replayFlight(
            FlightOutcome outcome,
            Consumer<Long> onConversationId,
            Consumer<AiChatResponse> onContentComplete) {
        if (onConversationId != null) {
            onConversationId.accept(outcome.response().getConversationId());
        }
        if (!outcome.complete()) {
            return new AiChatStreamResult(outcome.response(), false);
        }
        if (onContentComplete != null) {
            onContentComplete.accept(outcome.response());
        }
        RuntimeException failure = outcome.persistenceFailure() != null
                ? outcome.persistenceFailure()
                : outcome.callbackFailure();
        if (failure != null) {
            throw failure;
        }
        return new AiChatStreamResult(outcome.response(), true);
    }

    private RuntimeException invokeContentComplete(
            Consumer<AiChatResponse> onContentComplete,
            AiChatResponse response) {
        if (onContentComplete == null) {
            return null;
        }
        try {
            onContentComplete.accept(response);
            return null;
        } catch (RuntimeException error) {
            return error;
        }
    }

    private void normalizeResponse(AiChatResponse response, Long conversationId, String turnId) {
        if (response.getTurnId() == null || response.getTurnId().isBlank()) {
            response.setTurnId(turnId);
        }
        response.setConversationId(conversationId);
    }

    private void applyPersistedMetadata(
            AiChatResponse response,
            AiConversationStore.PersistedExchange saved) {
        response.setUserMessageId(saved.userMessageId());
        response.setAssistantMessageId(saved.assistantMessageId());
        response.setConversationTitle(saved.title());
    }

    private AiChatResponse responseFromPersisted(
            AiConversationStore.PersistedExchange persisted, Long conversationId, String turnId) {
        AiChatResponse response = new AiChatResponse(persisted.reply(), "history");
        response.setTurnId(turnId);
        response.setConversationId(conversationId);
        response.setUserMessageId(persisted.userMessageId());
        response.setAssistantMessageId(persisted.assistantMessageId());
        response.setConversationTitle(persisted.title());
        response.setDataSources(persisted.dataSources());
        response.setSuggestions(persisted.suggestions());
        response.setCharts(persisted.charts());
        response.setActionCards(persisted.actionCards());
        return response;
    }

    private String logicalTurnId(String requestedTurnId) {
        if (requestedTurnId == null || requestedTurnId.isBlank()) {
            return "legacy-" + UUID.randomUUID();
        }
        return requestedTurnId;
    }

    private String flightKey(SecurityUser user, Long conversationId, String turnId) {
        String conversationPart = conversationId == null ? "<new>" : conversationId.toString();
        return user.getId() + ":" + user.getRoleCode().toUpperCase() + ":"
                + conversationPart + ":" + turnId;
    }

    private String registerResolvedConversationFlight(
            SecurityUser user,
            Long conversationId,
            String turnId,
            CompletableFuture<FlightOutcome> flight) {
        String resolvedKey = flightKey(user, conversationId, turnId);
        inFlight.putIfAbsent(resolvedKey, flight);
        return resolvedKey;
    }

    private Long ensureConversationId(SecurityUser user, Long conversationId) {
        if (conversationId != null) {
            return conversationId;
        }
        BizAiConversation created = store.create(user);
        if (created == null || created.getId() == null) {
            throw new BusinessException("会话创建失败");
        }
        return created.getId();
    }

    private FlightOutcome await(CompletableFuture<FlightOutcome> flight) {
        try {
            return flight.join();
        } catch (java.util.concurrent.CompletionException error) {
            Throwable cause = error.getCause();
            if (cause instanceof RuntimeException runtime) throw runtime;
            throw error;
        }
    }

    private record FlightOutcome(
            AiChatResponse response,
            boolean complete,
            RuntimeException persistenceFailure,
            RuntimeException callbackFailure) {

        private static FlightOutcome complete(AiChatResponse response) {
            return new FlightOutcome(response, true, null, null);
        }

        private static FlightOutcome complete(AiChatResponse response, RuntimeException callbackFailure) {
            return new FlightOutcome(response, true, null, callbackFailure);
        }

        private static FlightOutcome partial(AiChatResponse response) {
            return new FlightOutcome(response, false, null, null);
        }

        private static FlightOutcome persistenceFailure(
                AiChatResponse response,
                RuntimeException persistenceFailure) {
            return new FlightOutcome(response, true, persistenceFailure, null);
        }

        private static FlightOutcome persistenceFailure(
                AiChatResponse response,
                RuntimeException persistenceFailure,
                RuntimeException callbackFailure) {
            return new FlightOutcome(response, true, persistenceFailure, callbackFailure);
        }
    }
}
