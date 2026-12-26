package com.jiakao.ydt.ai.history;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.copilot.dto.AiActionCardVO;
import com.jiakao.ydt.dto.AiChatRequest;
import com.jiakao.ydt.dto.AiChatResponse;
import com.jiakao.ydt.dto.AiChatStreamResult;
import com.jiakao.ydt.dto.AiMessage;
import com.jiakao.ydt.entity.BizAiConversation;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.OpenAiChatService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiConversationChatServiceTest {

    private OpenAiChatService chatService;
    private AiConversationService conversationService;
    private AiConversationStore store;
    private AiConversationChatService service;
    private SecurityUser user;

    @BeforeEach
    void setUp() {
        chatService = mock(OpenAiChatService.class);
        conversationService = mock(AiConversationService.class);
        store = mock(AiConversationStore.class);
        service = new AiConversationChatService(chatService, conversationService, store);
        user = new SecurityUser(7L, "student", "", "STUDENT", null, true);
    }

    @Test
    void authenticatedChatReplacesClientHistoryWithDatabaseHistory() {
        AiChatRequest request = request("当前问题", 9L, List.of(message("user", "伪造历史")));
        when(conversationService.historyForPrompt(user, 9L))
                .thenReturn(List.of(message("assistant", "数据库历史")));
        when(chatService.chat(same(user), any())).thenReturn(new AiChatResponse("回答", "model"));
        when(store.appendExchange(any(), eq(9L), eq("turn-1"), eq("当前问题"), any()))
                .thenReturn(new AiConversationStore.PersistedExchange(101L, 102L, "当前问题"));

        service.chat(user, request);

        ArgumentCaptor<AiChatRequest> trusted = ArgumentCaptor.forClass(AiChatRequest.class);
        verify(chatService).chat(same(user), trusted.capture());
        assertThat(trusted.getValue().getHistory()).extracting(AiMessage::getContent)
                .containsExactly("数据库历史");
        assertThat(trusted.getValue().getConversationId()).isEqualTo(9L);
        assertThat(trusted.getValue().getTurnId()).isEqualTo("turn-1");
    }

    @Test
    void completedTurnReusesPersistedReplyWithoutCallingProvider() {
        AiConversationStore.PersistedExchange persisted =
                new AiConversationStore.PersistedExchange(101L, 102L, "问题", "问题", "历史回答");
        when(store.completedExchange(user, 9L, "turn-1")).thenReturn(persisted);

        AiChatResponse response = service.chat(user, request("问题", 9L, List.of()));

        assertThat(response.getReply()).isEqualTo("历史回答");
        assertThat(response.getUserMessageId()).isEqualTo(101L);
        verify(chatService, never()).chat(any(), any());
        verify(store, never()).appendExchange(any(), any(), any(), any(), any());
    }

    @Test
    void successfulReplyPersistsOneExchangeAndReturnsIds() {
        when(conversationService.historyForPrompt(user, 9L)).thenReturn(List.of());
        when(chatService.chat(any(), any())).thenReturn(new AiChatResponse("回答", "model"));
        when(store.appendExchange(any(), eq(9L), eq("turn-1"), eq("问题"), any()))
                .thenReturn(new AiConversationStore.PersistedExchange(101L, 102L, "问题"));

        AiChatResponse response = service.chat(user, request("问题", 9L, List.of()));

        assertThat(response.getConversationId()).isEqualTo(9L);
        assertThat(response.getUserMessageId()).isEqualTo(101L);
        assertThat(response.getAssistantMessageId()).isEqualTo(102L);
        assertThat(response.getConversationTitle()).isEqualTo("问题");
    }

    @Test
    void sameTurnUsesSingleProviderFlightAndSharesCompletedReply() throws Exception {
        when(conversationService.historyForPrompt(user, 9L)).thenReturn(List.of());
        when(store.completedExchange(user, 9L, "turn-1")).thenReturn(null);
        CountDownLatch providersStarted = new CountDownLatch(1);
        CountDownLatch secondRequestReady = new CountDownLatch(1);
        CountDownLatch releaseProvider = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        when(chatService.chat(same(user), any())).thenAnswer(invocation -> {
            int call = calls.updateAndGet(value -> value + 1);
            if (call > 1) {
                throw new AssertionError("same logical turn invoked provider twice");
            }
            providersStarted.countDown();
            releaseProvider.await(3, TimeUnit.SECONDS);
            return new AiChatResponse("唯一回答", "model");
        });
        when(store.appendExchange(any(), eq(9L), eq("turn-1"), eq("问题"), any()))
                .thenReturn(new AiConversationStore.PersistedExchange(101L, 102L, "问题", "问题", "唯一回答"));

        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<AiChatResponse> first = workers.submit(() -> service.chat(user, request("问题", 9L, List.of())));
            assertThat(providersStarted.await(3, TimeUnit.SECONDS)).isTrue();
            Future<AiChatResponse> second = workers.submit(() -> {
                secondRequestReady.countDown();
                return service.chat(user, request("问题", 9L, List.of()));
            });
            assertThat(secondRequestReady.await(3, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(100);
            releaseProvider.countDown();

            assertThat(first.get(3, TimeUnit.SECONDS).getReply()).isEqualTo("唯一回答");
            assertThat(second.get(3, TimeUnit.SECONDS).getReply()).isEqualTo("唯一回答");
            assertThat(calls).hasValue(1);
            assertThat(first.get().getReply()).isEqualTo(second.get().getReply());
            verify(store, times(1)).appendExchange(any(), eq(9L), eq("turn-1"), eq("问题"), any());
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void sameTurnIdAcrossConversationsUsesIndependentProviderFlightsAndPersistence() throws Exception {
        when(store.completedExchange(user, 41L, "turn-1")).thenReturn(null);
        when(store.completedExchange(user, 42L, "turn-1")).thenReturn(null);
        when(conversationService.historyForPrompt(user, 41L)).thenReturn(List.of());
        when(conversationService.historyForPrompt(user, 42L)).thenReturn(List.of());

        CountDownLatch providersStarted = new CountDownLatch(2);
        CountDownLatch releaseProviders = new CountDownLatch(1);
        AtomicInteger providerCalls = new AtomicInteger();
        when(chatService.chat(same(user), any())).thenAnswer(invocation -> {
            AiChatRequest trusted = invocation.getArgument(1);
            Long conversationId = trusted.getConversationId();
            providerCalls.incrementAndGet();
            providersStarted.countDown();
            assertThat(releaseProviders.await(3, TimeUnit.SECONDS)).isTrue();
            return response("turn-1", "回答-" + conversationId);
        });
        when(store.appendExchange(any(), any(), eq("turn-1"), eq("问题"), any()))
                .thenAnswer(invocation -> {
                    Long conversationId = invocation.getArgument(1);
                    AiChatResponse response = invocation.getArgument(4);
                    return new AiConversationStore.PersistedExchange(
                            conversationId * 10 + 1,
                            conversationId * 10 + 2,
                            "标题-" + conversationId,
                            "问题",
                            response.getReply());
                });

        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<AiChatResponse> first = workers.submit(
                    () -> service.chat(user, request("问题", 41L, List.of())));
            Future<AiChatResponse> second = workers.submit(
                    () -> service.chat(user, request("问题", 42L, List.of())));

            assertThat(providersStarted.await(3, TimeUnit.SECONDS)).isTrue();
            releaseProviders.countDown();

            AiChatResponse firstResponse = first.get(3, TimeUnit.SECONDS);
            AiChatResponse secondResponse = second.get(3, TimeUnit.SECONDS);
            assertThat(providerCalls).hasValue(2);
            assertThat(firstResponse.getConversationId()).isEqualTo(41L);
            assertThat(firstResponse.getReply()).isEqualTo("回答-41");
            assertThat(firstResponse.getUserMessageId()).isEqualTo(411L);
            assertThat(firstResponse.getAssistantMessageId()).isEqualTo(412L);
            assertThat(firstResponse.getConversationTitle()).isEqualTo("标题-41");
            assertThat(secondResponse.getConversationId()).isEqualTo(42L);
            assertThat(secondResponse.getReply()).isEqualTo("回答-42");
            assertThat(secondResponse.getUserMessageId()).isEqualTo(421L);
            assertThat(secondResponse.getAssistantMessageId()).isEqualTo(422L);
            assertThat(secondResponse.getConversationTitle()).isEqualTo("标题-42");
            verify(store).appendExchange(user, 41L, "turn-1", "问题", firstResponse);
            verify(store).appendExchange(user, 42L, "turn-1", "问题", secondResponse);
        } finally {
            releaseProviders.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    void sameTurnIdAcrossConversationsUsesIndependentStreamingFlightsAndPersistence() throws Exception {
        when(store.completedExchange(user, 51L, "turn-1")).thenReturn(null);
        when(store.completedExchange(user, 52L, "turn-1")).thenReturn(null);
        when(conversationService.historyForPrompt(user, 51L)).thenReturn(List.of());
        when(conversationService.historyForPrompt(user, 52L)).thenReturn(List.of());

        CountDownLatch providersStarted = new CountDownLatch(2);
        CountDownLatch releaseProviders = new CountDownLatch(1);
        AtomicInteger providerCalls = new AtomicInteger();
        when(chatService.streamResult(same(user), any(), any())).thenAnswer(invocation -> {
            AiChatRequest trusted = invocation.getArgument(1);
            Long conversationId = trusted.getConversationId();
            providerCalls.incrementAndGet();
            providersStarted.countDown();
            assertThat(releaseProviders.await(3, TimeUnit.SECONDS)).isTrue();
            return new AiChatStreamResult(response("turn-1", "流式回答-" + conversationId), true);
        });
        when(store.appendExchange(any(), any(), eq("turn-1"), eq("问题"), any()))
                .thenAnswer(invocation -> {
                    Long conversationId = invocation.getArgument(1);
                    AiChatResponse response = invocation.getArgument(4);
                    return new AiConversationStore.PersistedExchange(
                            conversationId * 10 + 1,
                            conversationId * 10 + 2,
                            "流式标题-" + conversationId,
                            "问题",
                            response.getReply());
                });

        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<AiChatStreamResult> first = workers.submit(() -> service.streamResult(
                    user, request("问题", 51L, List.of()), ignored -> { }, ignored -> { }, ignored -> { }));
            Future<AiChatStreamResult> second = workers.submit(() -> service.streamResult(
                    user, request("问题", 52L, List.of()), ignored -> { }, ignored -> { }, ignored -> { }));

            assertThat(providersStarted.await(3, TimeUnit.SECONDS)).isTrue();
            releaseProviders.countDown();

            AiChatStreamResult firstResult = first.get(3, TimeUnit.SECONDS);
            AiChatStreamResult secondResult = second.get(3, TimeUnit.SECONDS);
            assertThat(providerCalls).hasValue(2);
            assertThat(firstResult.response().getConversationId()).isEqualTo(51L);
            assertThat(firstResult.response().getReply()).isEqualTo("流式回答-51");
            assertThat(firstResult.response().getUserMessageId()).isEqualTo(511L);
            assertThat(firstResult.response().getAssistantMessageId()).isEqualTo(512L);
            assertThat(secondResult.response().getConversationId()).isEqualTo(52L);
            assertThat(secondResult.response().getReply()).isEqualTo("流式回答-52");
            assertThat(secondResult.response().getUserMessageId()).isEqualTo(521L);
            assertThat(secondResult.response().getAssistantMessageId()).isEqualTo(522L);
            verify(store).appendExchange(user, 51L, "turn-1", "问题", firstResult.response());
            verify(store).appendExchange(user, 52L, "turn-1", "问题", secondResult.response());
        } finally {
            releaseProviders.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    void concurrentFirstChatTurnCreatesOneConversationAndSharesLeaderResponse() throws Exception {
        CountDownLatch providerStarted = new CountDownLatch(1);
        CountDownLatch releaseProvider = new CountDownLatch(1);
        AtomicInteger createCalls = new AtomicInteger();
        AtomicInteger providerCalls = new AtomicInteger();
        when(store.create(user)).thenAnswer(invocation -> conversation(
                createCalls.incrementAndGet() == 1 ? 15L : 16L));
        when(store.completedExchange(user, 15L, "turn-1")).thenReturn(null);
        when(store.completedExchange(user, 16L, "turn-1")).thenReturn(null);
        when(conversationService.historyForPrompt(user, 15L)).thenReturn(List.of());
        when(conversationService.historyForPrompt(user, 16L)).thenReturn(List.of());
        when(chatService.chat(same(user), any())).thenAnswer(invocation -> {
            providerCalls.incrementAndGet();
            providerStarted.countDown();
            assertThat(releaseProvider.await(3, TimeUnit.SECONDS)).isTrue();
            return response("turn-1", "唯一回答");
        });
        when(store.appendExchange(any(), any(), eq("turn-1"), eq("问题"), any()))
                .thenAnswer(invocation -> {
                    Long conversationId = invocation.getArgument(1);
                    return new AiConversationStore.PersistedExchange(
                            conversationId == 15L ? 101L : 201L,
                            conversationId == 15L ? 102L : 202L,
                            "问题", "问题", "唯一回答");
                });

        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<AiChatResponse> leader = workers.submit(
                    () -> service.chat(user, request("问题", null, List.of())));
            assertThat(providerStarted.await(3, TimeUnit.SECONDS)).isTrue();
            CountDownLatch followerSubmitted = new CountDownLatch(1);
            Future<AiChatResponse> follower = workers.submit(() -> {
                followerSubmitted.countDown();
                return service.chat(user, request("问题", null, List.of()));
            });
            assertThat(followerSubmitted.await(3, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(250);
            releaseProvider.countDown();

            AiChatResponse leaderResponse = leader.get(3, TimeUnit.SECONDS);
            AiChatResponse followerResponse = follower.get(3, TimeUnit.SECONDS);
            assertThat(providerCalls).hasValue(1);
            verify(store, times(1)).create(user);
            verify(store, times(1)).appendExchange(
                    user, 15L, "turn-1", "问题", leaderResponse);
            assertThat(followerResponse).isSameAs(leaderResponse);
            assertThat(followerResponse.getConversationId()).isEqualTo(15L);
            assertThat(followerResponse.getReply()).isEqualTo("唯一回答");
            assertThat(followerResponse.getModel()).isEqualTo("model");
            assertThat(followerResponse.getTurnId()).isEqualTo("turn-1");
            assertThat(followerResponse.getUserMessageId()).isEqualTo(101L);
            assertThat(followerResponse.getAssistantMessageId()).isEqualTo(102L);
            assertThat(followerResponse.getConversationTitle()).isEqualTo("问题");
        } finally {
            releaseProvider.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    void sequentialFirstTurnRetryWithoutConversationIdReusesPersistedExchange() {
        AiConversationStore.PersistedExchange persisted =
                new AiConversationStore.PersistedExchange(101L, 102L, "问题", "问题", "唯一回答");
        when(store.completedTurn(user, "turn-1"))
                .thenReturn(new AiConversationStore.CompletedTurn(15L, persisted));

        AiChatResponse response = service.chat(user, request("问题", null, List.of()));

        assertThat(response.getConversationId()).isEqualTo(15L);
        assertThat(response.getReply()).isEqualTo("唯一回答");
        assertThat(response.getUserMessageId()).isEqualTo(101L);
        assertThat(response.getAssistantMessageId()).isEqualTo(102L);
        verify(store, never()).create(any());
        verify(chatService, never()).chat(any(), any());
    }

    @Test
    void concurrentFirstTurnRetryWithPersistedExchangeCompletesAllWaiters() throws Exception {
        AiConversationStore.PersistedExchange persisted =
                new AiConversationStore.PersistedExchange(101L, 102L, "问题", "问题", "唯一回答");
        CountDownLatch lookupStarted = new CountDownLatch(1);
        CountDownLatch releaseLookup = new CountDownLatch(1);
        when(store.completedTurn(user, "turn-1")).thenAnswer(invocation -> {
            lookupStarted.countDown();
            assertThat(releaseLookup.await(3, TimeUnit.SECONDS)).isTrue();
            return new AiConversationStore.CompletedTurn(15L, persisted);
        });

        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<AiChatResponse> first = workers.submit(
                    () -> service.chat(user, request("问题", null, List.of())));
            assertThat(lookupStarted.await(3, TimeUnit.SECONDS)).isTrue();
            Future<AiChatResponse> second = workers.submit(
                    () -> service.chat(user, request("问题", null, List.of())));

            releaseLookup.countDown();
            assertThat(first.get(3, TimeUnit.SECONDS).getReply()).isEqualTo("唯一回答");
            assertThat(second.get(3, TimeUnit.SECONDS).getReply()).isEqualTo("唯一回答");
        } finally {
            releaseLookup.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    void concurrentFirstStreamTurnCreatesOneConversationAndSharesLeaderResponse() throws Exception {
        CountDownLatch providerStarted = new CountDownLatch(1);
        CountDownLatch releaseProvider = new CountDownLatch(1);
        AtomicInteger createCalls = new AtomicInteger();
        AtomicInteger providerCalls = new AtomicInteger();
        when(store.create(user)).thenAnswer(invocation -> conversation(
                createCalls.incrementAndGet() == 1 ? 25L : 26L));
        when(store.completedExchange(user, 25L, "turn-1")).thenReturn(null);
        when(store.completedExchange(user, 26L, "turn-1")).thenReturn(null);
        when(conversationService.historyForPrompt(user, 25L)).thenReturn(List.of());
        when(conversationService.historyForPrompt(user, 26L)).thenReturn(List.of());
        when(chatService.streamResult(same(user), any(), any())).thenAnswer(invocation -> {
            providerCalls.incrementAndGet();
            providerStarted.countDown();
            assertThat(releaseProvider.await(3, TimeUnit.SECONDS)).isTrue();
            return new AiChatStreamResult(response("turn-1", "唯一流式回答"), true);
        });
        when(store.appendExchange(any(), any(), eq("turn-1"), eq("问题"), any()))
                .thenAnswer(invocation -> {
                    Long conversationId = invocation.getArgument(1);
                    return new AiConversationStore.PersistedExchange(
                            conversationId == 25L ? 301L : 401L,
                            conversationId == 25L ? 302L : 402L,
                            "问题", "问题", "唯一流式回答");
                });

        List<Long> leaderConversationIds = new ArrayList<>();
        List<Long> followerConversationIds = new ArrayList<>();
        AtomicReference<AiChatResponse> leaderComplete = new AtomicReference<>();
        AtomicReference<AiChatResponse> followerComplete = new AtomicReference<>();
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<AiChatStreamResult> leader = workers.submit(() -> service.streamResult(
                    user, request("问题", null, List.of()), leaderConversationIds::add,
                    ignored -> { }, leaderComplete::set));
            assertThat(providerStarted.await(3, TimeUnit.SECONDS)).isTrue();
            CountDownLatch followerSubmitted = new CountDownLatch(1);
            Future<AiChatStreamResult> follower = workers.submit(() -> {
                followerSubmitted.countDown();
                return service.streamResult(
                        user, request("问题", null, List.of()), followerConversationIds::add,
                        ignored -> { }, followerComplete::set);
            });
            assertThat(followerSubmitted.await(3, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(250);
            releaseProvider.countDown();

            AiChatStreamResult leaderResult = leader.get(3, TimeUnit.SECONDS);
            AiChatStreamResult followerResult = follower.get(3, TimeUnit.SECONDS);
            assertThat(providerCalls).hasValue(1);
            verify(store, times(1)).create(user);
            verify(store, times(1)).appendExchange(
                    user, 25L, "turn-1", "问题", leaderResult.response());
            assertThat(leaderResult.complete()).isTrue();
            assertThat(followerResult.complete()).isTrue();
            assertThat(followerResult.response()).isSameAs(leaderResult.response());
            assertThat(followerResult.response().getConversationId()).isEqualTo(25L);
            assertThat(followerResult.response().getReply()).isEqualTo("唯一流式回答");
            assertThat(followerResult.response().getModel()).isEqualTo("model");
            assertThat(followerResult.response().getTurnId()).isEqualTo("turn-1");
            assertThat(followerResult.response().getUserMessageId()).isEqualTo(301L);
            assertThat(followerResult.response().getAssistantMessageId()).isEqualTo(302L);
            assertThat(followerResult.response().getConversationTitle()).isEqualTo("问题");
            assertThat(leaderConversationIds).containsExactly(25L);
            assertThat(followerConversationIds).containsExactly(25L);
            assertThat(leaderComplete).hasValue(leaderResult.response());
            assertThat(followerComplete).hasValue(leaderResult.response());
        } finally {
            releaseProvider.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    void firstTurnRetryWithConversationIdJoinsTheOriginalFlight() throws Exception {
        CountDownLatch providerStarted = new CountDownLatch(1);
        CountDownLatch retrySubmitted = new CountDownLatch(1);
        CountDownLatch releaseProvider = new CountDownLatch(1);
        AtomicInteger providerCalls = new AtomicInteger();
        BizAiConversation created = conversation(25L);
        AiChatResponse completed = response("turn-1", "唯一流式回答");

        when(store.create(user)).thenReturn(created);
        when(store.completedExchange(user, 25L, "turn-1")).thenReturn(null);
        when(conversationService.historyForPrompt(user, 25L)).thenReturn(List.of());
        when(chatService.streamResult(same(user), any(), any())).thenAnswer(invocation -> {
            int call = providerCalls.incrementAndGet();
            providerStarted.countDown();
            if (call == 1) {
                assertThat(releaseProvider.await(3, TimeUnit.SECONDS)).isTrue();
            }
            return new AiChatStreamResult(completed, true);
        });
        when(store.appendExchange(any(), eq(25L), eq("turn-1"), eq("问题"), same(completed)))
                .thenReturn(new AiConversationStore.PersistedExchange(
                        301L, 302L, "问题", "问题", "唯一流式回答"));

        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<AiChatStreamResult> leader = workers.submit(() -> service.streamResult(
                    user, request("问题", null, List.of()), ignored -> { }, ignored -> { }, ignored -> { }));
            assertThat(providerStarted.await(3, TimeUnit.SECONDS)).isTrue();

            Future<AiChatStreamResult> retry = workers.submit(() -> {
                retrySubmitted.countDown();
                return service.streamResult(
                        user, request("问题", 25L, List.of()), ignored -> { }, ignored -> { }, ignored -> { });
            });
            assertThat(retrySubmitted.await(3, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> retry.get(250, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);

            releaseProvider.countDown();
            assertThat(leader.get(3, TimeUnit.SECONDS).response()).isSameAs(completed);
            assertThat(retry.get(3, TimeUnit.SECONDS).response()).isSameAs(completed);
            assertThat(providerCalls).hasValue(1);
            verify(store, times(1)).create(user);
            verify(store, times(1)).appendExchange(
                    user, 25L, "turn-1", "问题", completed);
        } finally {
            releaseProvider.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    void concurrentPartialStreamFollowerReceivesTheLeaderPartialResult() throws Exception {
        when(conversationService.historyForPrompt(user, 9L)).thenReturn(List.of());
        CountDownLatch providerStarted = new CountDownLatch(1);
        CountDownLatch followerSubmitted = new CountDownLatch(1);
        CountDownLatch releaseProvider = new CountDownLatch(1);
        AtomicInteger providerCalls = new AtomicInteger();
        List<Long> followerConversationIds = new ArrayList<>();
        AiChatResponse partial = response("turn-1", "未完成");
        when(chatService.streamResult(same(user), any(), any())).thenAnswer(invocation -> {
            providerCalls.incrementAndGet();
            providerStarted.countDown();
            assertThat(releaseProvider.await(3, TimeUnit.SECONDS)).isTrue();
            return new AiChatStreamResult(partial, false);
        });

        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<AiChatStreamResult> leader = workers.submit(() -> service.streamResult(
                    user, request("问题", 9L, List.of()), ignored -> { }, ignored -> { }, ignored -> { }));
            assertThat(providerStarted.await(3, TimeUnit.SECONDS)).isTrue();
            Future<AiChatStreamResult> follower = workers.submit(() -> {
                followerSubmitted.countDown();
                return service.streamResult(
                        user, request("问题", 9L, List.of()), followerConversationIds::add,
                        ignored -> { }, ignored -> { });
            });
            assertThat(followerSubmitted.await(3, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(100);
            releaseProvider.countDown();

            AiChatStreamResult leaderResult = leader.get(3, TimeUnit.SECONDS);
            AiChatStreamResult followerResult = follower.get(3, TimeUnit.SECONDS);

            assertThat(providerCalls).hasValue(1);
            assertThat(leaderResult.complete()).isFalse();
            assertThat(followerResult.complete()).isFalse();
            assertThat(followerResult.response()).isSameAs(partial);
            assertThat(followerConversationIds).containsExactly(9L);
        } finally {
            releaseProvider.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    void existingConversationStreamDoesNotCreateAnotherConversation() {
        when(conversationService.historyForPrompt(user, 42L)).thenReturn(List.of());
        when(chatService.streamResult(same(user), any(), any()))
                .thenReturn(new AiChatStreamResult(response("turn-1", "已有会话回答"), true));
        when(store.appendExchange(any(), eq(42L), eq("turn-1"), eq("问题"), any()))
                .thenReturn(new AiConversationStore.PersistedExchange(401L, 402L, "问题"));
        List<Long> conversationIds = new ArrayList<>();

        AiChatStreamResult result = service.streamResult(
                user, request("问题", 42L, List.of()), conversationIds::add, ignored -> { }, ignored -> { });

        assertThat(result.complete()).isTrue();
        assertThat(result.response().getConversationId()).isEqualTo(42L);
        assertThat(conversationIds).containsExactly(42L);
        verify(store, never()).create(any());
        verify(store).appendExchange(user, 42L, "turn-1", "问题", result.response());
    }

    @Test
    void differentTurnIdsRunProviderFlightsConcurrently() throws Exception {
        when(conversationService.historyForPrompt(user, 9L)).thenReturn(List.of());
        CountDownLatch providersStarted = new CountDownLatch(2);
        CountDownLatch releaseProviders = new CountDownLatch(1);
        AtomicInteger providerCalls = new AtomicInteger();
        when(chatService.streamResult(same(user), any(), any())).thenAnswer(invocation -> {
            AiChatRequest providerRequest = invocation.getArgument(1);
            providerCalls.incrementAndGet();
            providersStarted.countDown();
            assertThat(releaseProviders.await(3, TimeUnit.SECONDS)).isTrue();
            return new AiChatStreamResult(
                    response(providerRequest.getTurnId(), providerRequest.getMessage()), true);
        });
        when(store.appendExchange(any(), eq(9L), anyString(), anyString(), any()))
                .thenReturn(new AiConversationStore.PersistedExchange(501L, 502L, "问题"));

        AiChatRequest firstRequest = request("问题一", 9L, List.of());
        firstRequest.setTurnId("turn-a");
        AiChatRequest secondRequest = request("问题二", 9L, List.of());
        secondRequest.setTurnId("turn-b");
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<AiChatStreamResult> first = workers.submit(() -> service.streamResult(
                    user, firstRequest, ignored -> { }, ignored -> { }, ignored -> { }));
            Future<AiChatStreamResult> second = workers.submit(() -> service.streamResult(
                    user, secondRequest, ignored -> { }, ignored -> { }, ignored -> { }));

            assertThat(providersStarted.await(2, TimeUnit.SECONDS)).isTrue();
            releaseProviders.countDown();

            assertThat(first.get(3, TimeUnit.SECONDS).response().getTurnId()).isEqualTo("turn-a");
            assertThat(second.get(3, TimeUnit.SECONDS).response().getTurnId()).isEqualTo("turn-b");
            assertThat(providerCalls).hasValue(2);
        } finally {
            releaseProviders.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    void providerFailureClearsTheFlightSoTheSameTurnCanRetry() {
        when(conversationService.historyForPrompt(user, 9L)).thenReturn(List.of());
        AiChatResponse retryResponse = response("turn-1", "重试成功");
        when(chatService.streamResult(same(user), any(), any()))
                .thenThrow(new BusinessException("AI 暂不可用"))
                .thenReturn(new AiChatStreamResult(retryResponse, true));
        when(store.appendExchange(any(), eq(9L), eq("turn-1"), eq("问题"), same(retryResponse)))
                .thenReturn(new AiConversationStore.PersistedExchange(601L, 602L, "问题"));

        assertThatThrownBy(() -> service.streamResult(
                user, request("问题", 9L, List.of()), ignored -> { }, ignored -> { }, ignored -> { }))
                .hasMessage("AI 暂不可用");

        AiChatStreamResult retried = service.streamResult(
                user, request("问题", 9L, List.of()), ignored -> { }, ignored -> { }, ignored -> { });

        assertThat(retried.complete()).isTrue();
        assertThat(retried.response()).isSameAs(retryResponse);
        verify(chatService, times(2)).streamResult(same(user), any(), any());
    }

    @Test
    void persistenceFailureClearsTheFlightSoTheSameTurnCanRetry() {
        when(conversationService.historyForPrompt(user, 9L)).thenReturn(List.of());
        AiChatResponse firstResponse = response("turn-1", "第一次回答");
        AiChatResponse retryResponse = response("turn-1", "重试回答");
        BusinessException persistenceFailure = new BusinessException("保存失败");
        when(chatService.streamResult(same(user), any(), any()))
                .thenReturn(new AiChatStreamResult(firstResponse, true))
                .thenReturn(new AiChatStreamResult(retryResponse, true));
        when(store.appendExchange(any(), eq(9L), eq("turn-1"), eq("问题"), any()))
                .thenThrow(persistenceFailure)
                .thenReturn(new AiConversationStore.PersistedExchange(701L, 702L, "问题"));

        assertThatThrownBy(() -> service.streamResult(
                user, request("问题", 9L, List.of()), ignored -> { }, ignored -> { }, ignored -> { }))
                .hasMessage("保存失败");

        AiChatStreamResult retried = service.streamResult(
                user, request("问题", 9L, List.of()), ignored -> { }, ignored -> { }, ignored -> { });

        assertThat(retried.complete()).isTrue();
        assertThat(retried.response()).isSameAs(retryResponse);
        verify(chatService, times(2)).streamResult(same(user), any(), any());
        verify(store, times(2)).appendExchange(any(), eq(9L), eq("turn-1"), eq("问题"), any());
    }

    @Test
    void concurrentPersistenceFailureFollowerReceivesCompleteBeforeTheFailure() throws Exception {
        when(conversationService.historyForPrompt(user, 9L)).thenReturn(List.of());
        CountDownLatch providerStarted = new CountDownLatch(1);
        CountDownLatch followerSubmitted = new CountDownLatch(1);
        CountDownLatch releaseProvider = new CountDownLatch(1);
        AtomicInteger providerCalls = new AtomicInteger();
        AtomicReference<AiChatResponse> leaderComplete = new AtomicReference<>();
        AtomicReference<AiChatResponse> followerComplete = new AtomicReference<>();
        AiChatResponse completed = response("turn-1", "完整回答");
        BusinessException persistenceFailure = new BusinessException("保存失败");
        when(chatService.streamResult(same(user), any(), any())).thenAnswer(invocation -> {
            providerCalls.incrementAndGet();
            providerStarted.countDown();
            assertThat(releaseProvider.await(3, TimeUnit.SECONDS)).isTrue();
            return new AiChatStreamResult(completed, true);
        });
        when(store.appendExchange(any(), eq(9L), eq("turn-1"), eq("问题"), same(completed)))
                .thenThrow(persistenceFailure);

        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<AiChatStreamResult> leader = workers.submit(() -> service.streamResult(
                    user, request("问题", 9L, List.of()), ignored -> { }, ignored -> { }, leaderComplete::set));
            assertThat(providerStarted.await(3, TimeUnit.SECONDS)).isTrue();
            Future<AiChatStreamResult> follower = workers.submit(() -> {
                followerSubmitted.countDown();
                return service.streamResult(
                        user, request("问题", 9L, List.of()), ignored -> { }, ignored -> { }, followerComplete::set);
            });
            assertThat(followerSubmitted.await(3, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(100);
            releaseProvider.countDown();

            assertThatThrownBy(() -> leader.get(3, TimeUnit.SECONDS))
                    .hasRootCauseMessage("保存失败");
            assertThatThrownBy(() -> follower.get(3, TimeUnit.SECONDS))
                    .hasRootCauseMessage("保存失败");
            assertThat(providerCalls).hasValue(1);
            assertThat(leaderComplete).hasValue(completed);
            assertThat(followerComplete).hasValue(completed);
            verify(store, times(1)).appendExchange(
                    user, 9L, "turn-1", "问题", completed);
        } finally {
            releaseProvider.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    void missingConversationIdCreatesOneForTheCurrentOwner() {
        BizAiConversation created = new BizAiConversation();
        created.setId(15L);
        when(store.create(user)).thenReturn(created);
        when(conversationService.historyForPrompt(user, 15L)).thenReturn(List.of());
        when(chatService.chat(any(), any())).thenReturn(new AiChatResponse("回答", "model"));
        when(store.appendExchange(any(), eq(15L), eq("turn-1"), eq("问题"), any()))
                .thenReturn(new AiConversationStore.PersistedExchange(201L, 202L, "问题"));

        AiChatResponse response = service.chat(user, request("问题", null, List.of()));

        assertThat(response.getConversationId()).isEqualTo(15L);
        verify(store).create(user);
    }

    @Test
    void providerFailureDoesNotPersistAnExchange() {
        when(conversationService.historyForPrompt(user, 9L)).thenReturn(List.of());
        when(chatService.chat(any(), any())).thenThrow(new BusinessException("AI 暂不可用"));

        assertThatThrownBy(() -> service.chat(user, request("问题", 9L, List.of())))
                .hasMessage("AI 暂不可用");
        verify(store, never()).appendExchange(any(), any(), any(), any(), any());
    }

    @Test
    void authenticatedStreamUsesDatabaseHistoryAndPersistsOnlyAfterCompletion() {
        when(conversationService.historyForPrompt(user, 9L))
                .thenReturn(List.of(message("assistant", "数据库历史")));
        when(store.appendExchange(any(), eq(9L), eq("turn-1"), eq("问题"), any()))
                .thenReturn(new AiConversationStore.PersistedExchange(101L, 102L, "问题"));
        when(chatService.streamResult(same(user), any(), any()))
                .thenAnswer(invocation -> {
                    Consumer<String> onDelta = invocation.getArgument(2);
                    onDelta.accept("第一段");
                    onDelta.accept("第二段");
                    return new AiChatStreamResult(new AiChatResponse("完整回答", "model"), true);
                });

        List<String> fragments = new ArrayList<>();
        AiChatResponse response = service.stream(
                user, request("问题", 9L, List.of(message("user", "伪造历史"))), ignored -> {
                }, fragments::add);

        ArgumentCaptor<AiChatRequest> trusted = ArgumentCaptor.forClass(AiChatRequest.class);
        verify(chatService).streamResult(same(user), trusted.capture(), any());
        assertThat(trusted.getValue().getHistory()).extracting(AiMessage::getContent)
                .containsExactly("数据库历史");
        assertThat(trusted.getValue().getTurnId()).isEqualTo("turn-1");
        assertThat(fragments).containsExactly("第一段", "第二段");
        verify(store).appendExchange(user, 9L, "turn-1", "问题", response);
        assertThat(response.getUserMessageId()).isEqualTo(101L);
        assertThat(response.getAssistantMessageId()).isEqualTo(102L);
        assertThat(response.getConversationTitle()).isEqualTo("问题");
    }

    @Test
    void failedAuthenticatedStreamDoesNotPersistAnExchange() {
        when(conversationService.historyForPrompt(user, 9L)).thenReturn(List.of());
        when(chatService.streamResult(any(), any(), any()))
                .thenThrow(new BusinessException("AI 暂不可用"));

        assertThatThrownBy(() -> service.stream(
                user, request("问题", 9L, List.of()), ignored -> {
                }, ignored -> {
                }))
                .hasMessage("AI 暂不可用");
        verify(store, never()).appendExchange(any(), any(), any(), any(), any());
    }

    @Test
    void authenticatedStreamSignalsContentBeforeSlowPersistence() {
        when(conversationService.historyForPrompt(user, 9L)).thenReturn(List.of());
        AiChatResponse completed = response("turn-1", "完整回答");
        when(chatService.streamResult(same(user), any(), any()))
                .thenReturn(new AiChatStreamResult(completed, true));
        List<String> order = new ArrayList<>();
        AtomicReference<String> completedTurnId = new AtomicReference<>();
        doAnswer(invocation -> {
            order.add("persist");
            return new AiConversationStore.PersistedExchange(101L, 102L, "问题");
        }).when(store).appendExchange(any(), eq(9L), eq("turn-1"), eq("问题"), any());

        service.streamResult(user, request("问题", 9L, List.of()), ignored -> { }, ignored -> { }, reply -> {
            order.add("complete");
            completedTurnId.set(reply.getTurnId());
        });

        assertThat(order).containsExactly("complete", "persist");
        assertThat(completedTurnId).hasValue("turn-1");
    }

    @Test
    void doesNotPersistCompleteReplyWhenCompleteCallbackFails() {
        when(conversationService.historyForPrompt(user, 9L)).thenReturn(List.of());
        AiChatResponse completed = response("turn-1", "完整回答");
        when(chatService.streamResult(same(user), any(), any()))
                .thenReturn(new AiChatStreamResult(completed, true));
        when(store.appendExchange(any(), eq(9L), eq("turn-1"), eq("问题"), same(completed)))
                .thenReturn(new AiConversationStore.PersistedExchange(101L, 102L, "问题"));

        assertThatThrownBy(() -> service.streamResult(
                user, request("问题", 9L, List.of()), ignored -> { }, ignored -> { }, ignored -> {
                    throw new IllegalStateException("client disconnected");
                })).isInstanceOf(IllegalStateException.class);

        verify(store, never()).appendExchange(any(), any(), any(), any(), any());
    }

    @Test
    void replayFlightPropagatesLeaderContentCallbackFailure() throws Exception {
        AiChatResponse completed = response("turn-1", "完整回答");
        completed.setConversationId(9L);
        IllegalStateException callbackFailure = new IllegalStateException("client disconnected");
        AtomicReference<Long> replayedConversationId = new AtomicReference<>();
        AtomicReference<AiChatResponse> followerComplete = new AtomicReference<>();

        assertThatThrownBy(() -> invokeReplayFlight(
                completed,
                callbackFailure,
                replayedConversationId::set,
                followerComplete::set))
                .isSameAs(callbackFailure);

        assertThat(replayedConversationId).hasValue(9L);
        assertThat(followerComplete).hasValue(completed);
    }

    @Test
    void partialStreamKeepsTheAnswerButDoesNotPersist() {
        AiChatResponse partial = response("turn-1", "未完成");
        when(chatService.streamResult(same(user), any(), any()))
                .thenReturn(new AiChatStreamResult(partial, false));
        AtomicBoolean completed = new AtomicBoolean();

        AiChatStreamResult result = service.streamResult(
                user, request("问题", 9L, List.of()), ignored -> { }, ignored -> { }, ignored -> completed.set(true));

        assertThat(result.complete()).isFalse();
        assertThat(completed).isFalse();
        verify(store, never()).appendExchange(any(), any(), any(), any(), any());
    }

    @Test
    void legacyChatWithoutTurnIdGeneratesBoundedTurnIdForProviderAndStore() {
        when(conversationService.historyForPrompt(user, 9L)).thenReturn(List.of());
        when(chatService.chat(any(), any())).thenReturn(new AiChatResponse("回答", "model"));
        when(store.appendExchange(any(), eq(9L), anyString(), eq("问题"), any()))
                .thenReturn(new AiConversationStore.PersistedExchange(101L, 102L, "问题"));
        AiChatRequest request = request("问题", 9L, List.of());
        request.setTurnId(null);

        AiChatResponse response = service.chat(user, request);

        ArgumentCaptor<AiChatRequest> trusted = ArgumentCaptor.forClass(AiChatRequest.class);
        verify(chatService).chat(same(user), trusted.capture());
        String turnId = trusted.getValue().getTurnId();
        assertThat(turnId).startsWith("legacy-").hasSizeLessThanOrEqualTo(64);
        verify(store).appendExchange(user, 9L, turnId, "问题", response);
    }

    @Test
    void legacyStreamWithoutTurnIdGeneratesBoundedTurnIdForProviderAndStore() {
        when(conversationService.historyForPrompt(user, 9L)).thenReturn(List.of());
        when(chatService.streamResult(same(user), any(), any()))
                .thenReturn(new AiChatStreamResult(new AiChatResponse("回答", "model"), true));
        when(store.appendExchange(any(), eq(9L), anyString(), eq("问题"), any()))
                .thenReturn(new AiConversationStore.PersistedExchange(101L, 102L, "问题"));
        AiChatRequest request = request("问题", 9L, List.of());
        request.setTurnId(null);

        AiChatStreamResult result = service.streamResult(user, request, ignored -> { }, ignored -> { }, ignored -> { });

        ArgumentCaptor<AiChatRequest> trusted = ArgumentCaptor.forClass(AiChatRequest.class);
        verify(chatService).streamResult(same(user), trusted.capture(), any());
        String turnId = trusted.getValue().getTurnId();
        assertThat(turnId).startsWith("legacy-").hasSizeLessThanOrEqualTo(64);
        verify(store).appendExchange(user, 9L, turnId, "问题", result.response());
    }

    @Test
    void completedTurnReplayPropagatesPersistedActionCards() {
        AiActionCardVO card = AiActionCardVO.smartDrillLaunch(
                "交通信号 · AI 靶向特训", "subtitle", 1, "SMART_DRILL", "交通信号", 15, "/app/mock-exam", "去开启 AI 靶向特训");
        AiConversationStore.PersistedExchange persisted = new AiConversationStore.PersistedExchange(
                101L, 102L, "标题", "问题", "历史回答",
                List.of("个人错题本"), List.of(), List.of(), List.of(card));
        when(store.completedExchange(user, 9L, "turn-1")).thenReturn(persisted);

        AiChatResponse response = service.chat(user, request("问题", 9L, List.of()));
        assertThat(response.getActionCards()).hasSize(1);
        assertThat(response.getActionCards().get(0).getType()).isEqualTo(AiActionCardVO.TYPE_SMART_DRILL_LAUNCH);
        assertThat(response.getActionCards().get(0).getChapter()).isEqualTo("交通信号");
    }

    private AiChatResponse response(String turnId, String reply) {
        AiChatResponse response = new AiChatResponse(reply, "model");
        response.setTurnId(turnId);
        response.setRetryable(false);
        return response;
    }

    private AiChatStreamResult invokeReplayFlight(
            AiChatResponse response,
            RuntimeException callbackFailure,
            Consumer<Long> onConversationId,
            Consumer<AiChatResponse> onContentComplete) throws Exception {
        Class<?> outcomeType = Class.forName(
                AiConversationChatService.class.getName() + "$FlightOutcome");
        Constructor<?> constructor = outcomeType.getDeclaredConstructor(
                AiChatResponse.class, boolean.class, RuntimeException.class, RuntimeException.class);
        constructor.setAccessible(true);
        Object outcome = constructor.newInstance(response, true, null, callbackFailure);

        Method replayFlight = AiConversationChatService.class.getDeclaredMethod(
                "replayFlight", outcomeType, Consumer.class, Consumer.class);
        replayFlight.setAccessible(true);
        try {
            return (AiChatStreamResult) replayFlight.invoke(
                    service, outcome, onConversationId, onContentComplete);
        } catch (InvocationTargetException error) {
            Throwable cause = error.getCause();
            if (cause instanceof Exception exception) {
                throw exception;
            }
            if (cause instanceof Error fatal) {
                throw fatal;
            }
            throw error;
        }
    }

    private BizAiConversation conversation(long id) {
        BizAiConversation conversation = new BizAiConversation();
        conversation.setId(id);
        return conversation;
    }

    private AiChatRequest request(String content, Long conversationId, List<AiMessage> history) {
        AiChatRequest request = new AiChatRequest();
        request.setMessage(content);
        request.setSubject(1);
        request.setConversationId(conversationId);
        request.setHistory(history);
        request.setTurnId("turn-1");
        return request;
    }

    private AiMessage message(String role, String content) {
        AiMessage message = new AiMessage();
        message.setRole(role);
        message.setContent(content);
        return message;
    }
}
