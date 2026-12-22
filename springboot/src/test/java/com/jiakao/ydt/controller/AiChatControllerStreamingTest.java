package com.jiakao.ydt.controller;

import com.jiakao.ydt.ai.chatagent.HomeChatAgentProperties;
import com.jiakao.ydt.ai.chatagent.HomeChatAgentService;
import com.jiakao.ydt.ai.chatagent.HomeChatSuggestionService;
import com.jiakao.ydt.ai.history.AiConversationChatService;
import com.jiakao.ydt.ai.history.AiConversationService;
import com.jiakao.ydt.ai.history.AiConversationStore;
import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.AiChatRequest;
import com.jiakao.ydt.dto.AiChatResponse;
import com.jiakao.ydt.dto.AiChatStreamResult;
import com.jiakao.ydt.dto.AiSuggestionsResponse;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.OpenAiChatService;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AiChatControllerStreamingTest {

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void exposesTheStreamingChatEndpointAsServerSentEvents() {
        Method method = Arrays.stream(AiChatController.class.getDeclaredMethods())
                .filter(candidate -> candidate.getName().equals("stream"))
                .findFirst()
                .orElseThrow();

        PostMapping mapping = method.getAnnotation(PostMapping.class);

        assertThat(mapping).isNotNull();
        assertThat(mapping.value()).containsExactly("/chat/stream");
        assertThat(mapping.produces()).contains(MediaType.TEXT_EVENT_STREAM_VALUE);
    }

    @Test
    void guestStreamingUsesTheStatelessProviderService() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        SseEmitter emitter = mock(SseEmitter.class);
        CountDownLatch terminal = terminalOnComplete(emitter);
        AiChatController controller = new EmitterFactoryController(
                openAi, conversation, guard, heartbeatExecutor(), emitter);
        AiChatRequest request = request();
        CountDownLatch invoked = new CountDownLatch(1);
        doAnswer(invocation -> {
            invoked.countDown();
            AiChatResponse response = new AiChatResponse("回答", "model");
            response.setTurnId(request.getTurnId());
            return new AiChatStreamResult(response, true);
        }).when(openAi).streamResult(isNull(), same(request), any());

        controller.stream(request, null);

        assertThat(invoked.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(terminal.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(eventNames(emitter, 1)).containsExactly("complete");
        verify(guard).checkChat(isNull(), same(request), isNull());
        verify(openAi).streamResult(isNull(), same(request), any());
        verify(conversation, never()).stream(any(), any(), any(), any());
    }

    @Test
    void guestStreamingUsesTheStreamResultStateMachine() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        SseEmitter emitter = mock(SseEmitter.class);
        CountDownLatch terminal = terminalOnComplete(emitter);
        AiChatController controller = new EmitterFactoryController(
                openAi, conversation, guard, heartbeatExecutor(), emitter);
        AiChatRequest request = request();
        CountDownLatch invoked = new CountDownLatch(1);
        doAnswer(invocation -> {
            invoked.countDown();
            return new AiChatStreamResult(new AiChatResponse("回答", "model"), true);
        }).when(openAi).streamResult(isNull(), same(request), any());

        controller.stream(request, null);

        assertThat(invoked.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(terminal.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(eventNames(emitter, 1)).containsExactly("complete");
        verify(openAi).streamResult(isNull(), same(request), any());
        verify(openAi, never()).stream(isNull(), same(request), any());
    }

    @Test
    void guestPartialResponseEmitsPartialAsTheOnlyContentTerminal() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        SseEmitter emitter = mock(SseEmitter.class);
        CountDownLatch terminal = terminalOnComplete(emitter);
        AiChatController controller = new EmitterFactoryController(
                openAi, mock(AiConversationChatService.class), mock(AiRequestGuard.class), heartbeatExecutor(), emitter);
        doAnswer(invocation -> new AiChatStreamResult(new AiChatResponse("未完成", "model"), false))
                .when(openAi).streamResult(isNull(), any(), any());

        controller.stream(request(), null);

        assertThat(terminal.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(eventNames(emitter, 1)).containsExactly("partial");
        verify(emitter).complete();
    }

    @Test
    void schedulesAndCancelsHeartbeatAroundGuestStream() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        ScheduledExecutorService heartbeatExecutor = mock(ScheduledExecutorService.class);
        ScheduledFuture<?> heartbeat = mock(ScheduledFuture.class);
        org.mockito.Mockito.<ScheduledFuture<?>>when(
                        heartbeatExecutor.scheduleAtFixedRate(any(Runnable.class), eq(15L), eq(15L), eq(TimeUnit.SECONDS)))
                .thenReturn(heartbeat);
        InOrder inOrder = inOrder(heartbeatExecutor, openAi, heartbeat);
        AiChatController controller = new AiChatController(openAi, conversation, guard, heartbeatExecutor);
        AiChatRequest request = request();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            entered.countDown();
            assertThat(release.await(2, TimeUnit.SECONDS)).isTrue();
            return new AiChatStreamResult(new AiChatResponse("回答", "model"), true);
        }).when(openAi).streamResult(isNull(), same(request), any());

        controller.stream(request, null);

        try {
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            inOrder.verify(heartbeatExecutor).scheduleAtFixedRate(
                    any(Runnable.class), eq(15L), eq(15L), eq(TimeUnit.SECONDS));
            inOrder.verify(openAi).streamResult(isNull(), same(request), any());
            verify(heartbeat, never()).cancel(false);
        } finally {
            release.countDown();
        }
        inOrder.verify(heartbeat, timeout(2000)).cancel(false);
    }

    @Test
    void cancelsTheRunningProviderWhenTheEmitterCompletes() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        ScheduledExecutorService heartbeatExecutor = heartbeatExecutor();
        SseEmitter emitter = mock(SseEmitter.class);
        EmitterCallbacks callbacks = captureCallbacks(emitter);
        AiChatController controller = new EmitterFactoryController(
                openAi, conversation, guard, heartbeatExecutor, emitter);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        doAnswer(invocation -> {
            entered.countDown();
            try {
                Thread.sleep(TimeUnit.SECONDS.toMillis(10));
            } catch (InterruptedException ignored) {
                interrupted.countDown();
            }
            return new AiChatStreamResult(new AiChatResponse("回答", "model"), true);
        }).when(openAi).streamResult(isNull(), any(), any());

        controller.stream(request(), null);
        assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
        callbacks.completion().get().run();

        assertThat(interrupted.await(2, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void cancelsTheRunningProviderWhenTheEmitterTimesOutOrErrors() throws Exception {
        assertProviderIsCancelled(callbacks -> callbacks.timeout().get().run());
        assertProviderIsCancelled(callbacks -> callbacks.error().get().accept(new IOException("disconnect")));
    }

    @Test
    void releasesAdmissionEvenWhenProviderIgnoresInterruptAfterClientDisconnects() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        SseEmitter emitter = mock(SseEmitter.class);
        EmitterCallbacks callbacks = captureCallbacks(emitter);
        AiChatController controller = new EmitterFactoryController(
                openAi, mock(AiConversationChatService.class), mock(AiRequestGuard.class), heartbeatExecutor(), emitter);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch releaseProvider = new CountDownLatch(1);
        doAnswer(invocation -> {
            entered.countDown();
            while (true) {
                try {
                    if (releaseProvider.await(25, TimeUnit.MILLISECONDS)) {
                        return new AiChatStreamResult(new AiChatResponse("回答", "model"), true);
                    }
                } catch (InterruptedException ignored) {
                    // Simulates a provider that does not stop on Future.cancel(true).
                }
            }
        }).when(openAi).streamResult(isNull(), any(), any());

        controller.stream(request(), null);
        assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
        callbacks.completion().get().run();

        java.lang.reflect.Field field = AiChatController.class.getDeclaredField("streamAdmission");
        field.setAccessible(true);
        java.util.concurrent.Semaphore admission = (java.util.concurrent.Semaphore) field.get(controller);
        assertThat(admission.tryAcquire(16, 2, TimeUnit.SECONDS)).isTrue();
        admission.release(16);
        releaseProvider.countDown();
        controller.destroy();
    }

    @Test
    void shutsDownItsOwnedDefaultHeartbeatExecutorOnDestroy() throws Exception {
        AiChatController controller = new AiChatController(
                mock(OpenAiChatService.class), mock(AiConversationChatService.class), mock(AiRequestGuard.class));
        java.lang.reflect.Field field = AiChatController.class.getDeclaredField("heartbeatExecutor");
        field.setAccessible(true);
        ScheduledExecutorService executor = (ScheduledExecutorService) field.get(controller);

        controller.destroy();

        assertThat(executor.isShutdown()).isTrue();
    }

    @Test
    void usesABoundedDaemonStreamExecutorWithFiniteCapacity() throws Exception {
        AiChatController controller = new AiChatController(
                mock(OpenAiChatService.class), mock(AiConversationChatService.class), mock(AiRequestGuard.class));
        java.lang.reflect.Field field = AiChatController.class.getDeclaredField("streamExecutor");
        field.setAccessible(true);
        ExecutorService executor = (ExecutorService) field.get(controller);
        assertThat(executor).isInstanceOf(ThreadPoolExecutor.class);
        ThreadPoolExecutor pool = (ThreadPoolExecutor) executor;
        assertThat(pool.getMaximumPoolSize()).isLessThan(Integer.MAX_VALUE);
        assertThat(pool.getQueue().remainingCapacity()).isLessThan(Integer.MAX_VALUE);

        CountDownLatch daemon = new CountDownLatch(1);
        pool.execute(() -> {
            assertThat(Thread.currentThread().isDaemon()).isTrue();
            daemon.countDown();
        });
        assertThat(daemon.await(2, TimeUnit.SECONDS)).isTrue();
        controller.destroy();
    }

    @Test
    void rejectedStreamSubmissionCancelsHeartbeatAndEmitsOneSafeErrorTerminal() throws Exception {
        ScheduledExecutorService heartbeatExecutor = heartbeatExecutor();
        ScheduledFuture<?> heartbeat = scheduledHeartbeat(heartbeatExecutor);
        ExecutorService rejectingExecutor = mock(ExecutorService.class);
        when(rejectingExecutor.submit(any(Runnable.class)))
                .thenThrow(new RejectedExecutionException("queue full"));
        SseEmitter emitter = mock(SseEmitter.class);
        CountDownLatch terminal = terminalOnComplete(emitter);
        AiChatController controller = new EmitterFactoryController(
                mock(OpenAiChatService.class), mock(AiConversationChatService.class), mock(AiRequestGuard.class),
                heartbeatExecutor, rejectingExecutor, emitter);

        controller.stream(request(), null);

        assertThat(terminal.await(2, TimeUnit.SECONDS)).isTrue();
        verify(rejectingExecutor).submit(any(Runnable.class));
        assertThat(eventNames(emitter, 1)).containsExactly("error");
        assertThat(eventData(emitter, 1)).containsExactly(Map.of(
                "message", "AI 服务暂时不可用，请稍后重试"));
        verify(heartbeat).cancel(false);

        java.lang.reflect.Field admissionField = AiChatController.class.getDeclaredField("streamAdmission");
        admissionField.setAccessible(true);
        java.util.concurrent.Semaphore admission =
                (java.util.concurrent.Semaphore) admissionField.get(controller);
        assertThat(admission.tryAcquire(16)).isTrue();
        admission.release(16);
    }

    @Test
    void rejectedHeartbeatStartupReleasesAdmissionForAllFutureStreams() throws Exception {
        ScheduledExecutorService heartbeatExecutor = mock(ScheduledExecutorService.class);
        when(heartbeatExecutor.scheduleAtFixedRate(
                any(Runnable.class), eq(15L), eq(15L), eq(TimeUnit.SECONDS)))
                .thenThrow(new RejectedExecutionException("scheduler stopped"));
        SseEmitter emitter = mock(SseEmitter.class);
        CountDownLatch terminal = terminalOnComplete(emitter);
        AiChatController controller = new EmitterFactoryController(
                mock(OpenAiChatService.class), mock(AiConversationChatService.class), mock(AiRequestGuard.class),
                heartbeatExecutor, emitter);

        controller.stream(request(), null);

        assertThat(terminal.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(eventNames(emitter, 1)).containsExactly("error");

        java.lang.reflect.Field admissionField = AiChatController.class.getDeclaredField("streamAdmission");
        admissionField.setAccessible(true);
        java.util.concurrent.Semaphore admission =
                (java.util.concurrent.Semaphore) admissionField.get(controller);
        assertThat(admission.tryAcquire(16)).isTrue();
        admission.release(16);
    }

    @Test
    void throwableEscapingTheStreamFutureStillEmitsRedactedErrorAndCompletes() throws Exception {
        ExecutorService streamExecutor = daemonSingleThreadExecutor();
        SseEmitter emitter = mock(SseEmitter.class);
        CountDownLatch terminal = terminalOnComplete(emitter);
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        doAnswer(invocation -> {
            throw new AssertionError("jdbc:mysql://user:password@db/private");
        }).when(openAi).streamResult(isNull(), any(), any());
        AiChatController controller = new EmitterFactoryController(
                openAi, mock(AiConversationChatService.class), mock(AiRequestGuard.class),
                heartbeatExecutor(), streamExecutor, emitter);

        controller.stream(request(), null);

        assertThat(terminal.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(eventNames(emitter, 1)).containsExactly("error");
        assertThat(eventData(emitter, 1)).containsExactly(Map.of(
                "message", "AI 服务暂时不可用，请稍后重试"));
        controller.destroy();
    }

    @Test
    void authenticatedStreamingUsesTheConversationService() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        SseEmitter emitter = mock(SseEmitter.class);
        CountDownLatch terminal = terminalOnComplete(emitter);
        AiChatController controller = new EmitterFactoryController(
                openAi, conversation, guard, heartbeatExecutor(), emitter);
        SecurityUser user = new SecurityUser(503L, "student", "", "STUDENT", null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        AiChatRequest request = request();
        CountDownLatch invoked = new CountDownLatch(1);
        doAnswer(invocation -> {
            invoked.countDown();
            AiChatResponse response = new AiChatResponse("回答", "model");
            response.setTurnId(request.getTurnId());
            return new AiChatStreamResult(response, true);
        }).when(conversation).streamResult(same(user), same(request), any(), any(), any());

        controller.stream(request, null);

        assertThat(invoked.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(terminal.await(2, TimeUnit.SECONDS)).isTrue();
        verify(guard).checkChat(same(user), same(request));
        verify(conversation).streamResult(same(user), same(request), any(), any(), any());
        verify(openAi, never()).streamResult(any(), any(), any());
    }

    @Test
    void authenticatedStreamingUsesTheAuthenticatedStreamResultStateMachine() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        SseEmitter emitter = mock(SseEmitter.class);
        CountDownLatch terminal = terminalOnComplete(emitter);
        AiChatController controller = new EmitterFactoryController(
                openAi, conversation, guard, heartbeatExecutor(), emitter);
        SecurityUser user = new SecurityUser(503L, "student", "", "STUDENT", null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        AiChatRequest request = request();
        CountDownLatch invoked = new CountDownLatch(1);
        doAnswer(invocation -> {
            invoked.countDown();
            return new AiChatStreamResult(new AiChatResponse("回答", "model"), true);
        }).when(conversation).streamResult(same(user), same(request), any(), any(), any());

        controller.stream(request, null);

        assertThat(invoked.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(terminal.await(2, TimeUnit.SECONDS)).isTrue();
        verify(conversation).streamResult(same(user), same(request), any(), any(), any());
        verify(conversation, never()).stream(same(user), same(request), any(), any());
    }

    @Test
    void normalizesSendAgainstCompletedEmitterAsClientDisconnect() throws Exception {
        AiChatController controller = new AiChatController(mock(OpenAiChatService.class));
        SseEmitter emitter = new SseEmitter();
        emitter.complete();
        Method sendEvent = AiChatController.class.getDeclaredMethod(
                "sendEvent", SseEmitter.class, String.class, Object.class);
        sendEvent.setAccessible(true);

        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(
                () -> sendEvent.invoke(controller, emitter, "delta", Map.of("content", "late")));

        assertThat(thrown).isInstanceOf(InvocationTargetException.class);
        Throwable cause = ((InvocationTargetException) thrown).getCause();
        assertThat(cause).isNotNull();
        assertThat(cause.getClass().getName())
                .isEqualTo("com.jiakao.ydt.controller.AiChatController$ClientDisconnectedException");
    }

    @Test
    void serializesAllLifecycleSendsWithTheLifecycleLock() throws Exception {
        Class<?> lifecycleType = Arrays.stream(AiChatController.class.getDeclaredClasses())
                .filter(candidate -> candidate.getSimpleName().equals("StreamLifecycle"))
                .findFirst()
                .orElseThrow();
        var constructor = lifecycleType.getDeclaredConstructor();
        constructor.setAccessible(true);
        Object lifecycle = constructor.newInstance();
        Method sendEvent = lifecycleType.getDeclaredMethod(
                "sendEvent", SseEmitter.class, String.class, Object.class);
        Method sendContentComplete = lifecycleType.getDeclaredMethod(
                "sendContentComplete", SseEmitter.class, AiChatResponse.class);
        Method sendHeartbeat = lifecycleType.getDeclaredMethod("sendHeartbeat", SseEmitter.class);
        sendEvent.setAccessible(true);
        sendContentComplete.setAccessible(true);
        sendHeartbeat.setAccessible(true);

        SseEmitter emitter = mock(SseEmitter.class);
        AtomicBoolean sending = new AtomicBoolean();
        AtomicBoolean overlapped = new AtomicBoolean();
        CountDownLatch firstSendEntered = new CountDownLatch(1);
        CountDownLatch releaseFirstSend = new CountDownLatch(1);
        CountDownLatch competingSendEntered = new CountDownLatch(1);
        CountDownLatch releaseCompetingSend = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger sendCalls = new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(invocation -> {
            if (!sending.compareAndSet(false, true)) {
                overlapped.set(true);
            }
            int sendCall = sendCalls.incrementAndGet();
            if (sendCall == 1) {
                firstSendEntered.countDown();
                assertThat(releaseFirstSend.await(2, TimeUnit.SECONDS)).isTrue();
            } else if (sendCall == 2) {
                competingSendEntered.countDown();
                assertThat(releaseCompetingSend.await(2, TimeUnit.SECONDS)).isTrue();
            }
            sending.set(false);
            return null;
        }).when(emitter).send(any(SseEmitter.SseEventBuilder.class));

        ExecutorService workers = Executors.newFixedThreadPool(3);
        try {
            Future<?> event = workers.submit(() -> invokeLifecycleMethod(
                    sendEvent, lifecycle, emitter, "delta", Map.of("content", "片段")));
            assertThat(firstSendEntered.await(2, TimeUnit.SECONDS)).isTrue();
            Future<?> complete = workers.submit(() -> invokeLifecycleMethod(
                    sendContentComplete, lifecycle, emitter,
                    new AiChatResponse("完整", "model")));
            assertThat(competingSendEntered.await(300, TimeUnit.MILLISECONDS)).isFalse();
            releaseFirstSend.countDown();
            assertThat(competingSendEntered.await(2, TimeUnit.SECONDS)).isTrue();
            releaseCompetingSend.countDown();

            event.get(2, TimeUnit.SECONDS);
            complete.get(2, TimeUnit.SECONDS);
            Future<?> heartbeat = workers.submit(() -> invokeLifecycleMethod(
                    sendHeartbeat, lifecycle, emitter));
            heartbeat.get(2, TimeUnit.SECONDS);
            assertThat(overlapped).isFalse();
            verify(emitter, times(3)).send(any(SseEmitter.SseEventBuilder.class));
        } finally {
            releaseFirstSend.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    void completionAfterCompleteEventDoesNotInterruptTheRealPersistenceFuture() throws Exception {
        assertCompleteThenLifecycleSignalDoesNotInterruptPersistence(
                callbacks -> callbacks.completion().get().run());
    }

    @Test
    void timeoutAfterCompleteEventDoesNotInterruptTheRealPersistenceFuture() throws Exception {
        assertCompleteThenLifecycleSignalDoesNotInterruptPersistence(
                callbacks -> callbacks.timeout().get().run());
    }

    @Test
    void errorAfterCompleteEventDoesNotInterruptTheRealPersistenceFuture() throws Exception {
        assertCompleteThenLifecycleSignalDoesNotInterruptPersistence(
                callbacks -> callbacks.error().get().accept(new IOException("client gone")));
    }

    @Test
    void persistenceFailureAfterCompleteEmitsPersistErrorWithoutSecondContentTerminal() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        AiChatController controller = new AiChatController(openAi, conversation, guard);
        SecurityUser user = new SecurityUser(503L, "student", "", "STUDENT", null, true);
        AiChatRequest request = request();
        AiChatResponse response = new AiChatResponse("完整回答", "model");
        response.setTurnId(request.getTurnId());
        doAnswer(invocation -> {
            invocation.<java.util.function.Consumer<AiChatResponse>>getArgument(4).accept(response);
            throw new BusinessException("保存失败");
        }).when(conversation).streamResult(same(user), same(request), any(), any(), any());

        SseEmitter emitter = mock(SseEmitter.class);
        invokeStreamAsync(controller, user, request, emitter);

        var events = org.mockito.ArgumentCaptor.forClass(SseEmitter.SseEventBuilder.class);
        verify(emitter, timeout(2000).times(2)).send(events.capture());
        assertThat(events.getAllValues()).hasSize(2);
        assertThat(eventNames(events.getAllValues())).containsExactly("complete", "persist_error");
        assertThat(events.getAllValues().get(0).build())
                .anySatisfy(item -> assertThat(item.getData()).isSameAs(response));
        assertThat(events.getAllValues().get(1).build())
                .anySatisfy(item -> assertThat(item.getData()).isEqualTo(
                        Map.of("turnId", request.getTurnId(), "message", "保存失败")));
        verify(emitter).complete();
    }

    @Test
    void concurrentAuthenticatedPersistenceFailureFollowersUsePersistErrorAfterComplete() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationService conversationHistory = mock(AiConversationService.class);
        AiConversationStore store = mock(AiConversationStore.class);
        AiConversationChatService conversation = new AiConversationChatService(
                openAi, conversationHistory, store);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        AiChatController controller = new AiChatController(openAi, conversation, guard);
        SecurityUser user = new SecurityUser(503L, "student", "", "STUDENT", null, true);
        AiChatRequest request = request();
        request.setConversationId(9L);
        AiChatResponse response = new AiChatResponse("完整回答", "model");
        response.setTurnId(request.getTurnId());
        when(conversationHistory.historyForPrompt(user, 9L)).thenReturn(List.of());
        CountDownLatch providerStarted = new CountDownLatch(1);
        CountDownLatch releaseProvider = new CountDownLatch(1);
        when(openAi.streamResult(same(user), any(), any())).thenAnswer(invocation -> {
            providerStarted.countDown();
            assertThat(releaseProvider.await(2, TimeUnit.SECONDS)).isTrue();
            return new AiChatStreamResult(response, true);
        });
        when(store.appendExchange(any(), eq(9L), eq("turn-1"), eq(request.getMessage()), same(response)))
                .thenThrow(new BusinessException("保存失败"));

        SseEmitter first = mock(SseEmitter.class);
        SseEmitter second = mock(SseEmitter.class);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<?> firstTask = workers.submit(() -> {
                try {
                    invokeStreamAsync(controller, user, request, first);
                } catch (Exception error) {
                    throw new AssertionError(error);
                }
            });
            assertThat(providerStarted.await(2, TimeUnit.SECONDS)).isTrue();
            Future<?> secondTask = workers.submit(() -> {
                try {
                    invokeStreamAsync(controller, user, request, second);
                } catch (Exception error) {
                    throw new AssertionError(error);
                }
            });
            Thread.sleep(100);
            releaseProvider.countDown();
            firstTask.get(2, TimeUnit.SECONDS);
            secondTask.get(2, TimeUnit.SECONDS);

            assertThat(eventNames(first, 3)).containsExactly("start", "complete", "persist_error");
            assertThat(eventNames(second, 3)).containsExactly("start", "complete", "persist_error");
            verify(openAi, times(1)).streamResult(same(user), any(), any());
        } finally {
            releaseProvider.countDown();
            workers.shutdownNow();
            controller.destroy();
        }
    }

    @Test
    void concurrentAuthenticatedPartialFollowerReceivesStartAndPartial() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationService conversationHistory = mock(AiConversationService.class);
        AiConversationStore store = mock(AiConversationStore.class);
        AiConversationChatService conversation = new AiConversationChatService(
                openAi, conversationHistory, store);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        AiChatController controller = new AiChatController(openAi, conversation, guard);
        SecurityUser user = new SecurityUser(503L, "student", "", "STUDENT", null, true);
        AiChatRequest request = request();
        request.setConversationId(9L);
        AiChatResponse partial = new AiChatResponse("未完成回答", "model");
        partial.setTurnId(request.getTurnId());
        when(conversationHistory.historyForPrompt(user, 9L)).thenReturn(List.of());
        CountDownLatch providerStarted = new CountDownLatch(1);
        CountDownLatch releaseProvider = new CountDownLatch(1);
        when(openAi.streamResult(same(user), any(), any())).thenAnswer(invocation -> {
            providerStarted.countDown();
            assertThat(releaseProvider.await(2, TimeUnit.SECONDS)).isTrue();
            return new AiChatStreamResult(partial, false);
        });

        SseEmitter first = mock(SseEmitter.class);
        SseEmitter second = mock(SseEmitter.class);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<?> firstTask = workers.submit(() -> {
                try {
                    invokeStreamAsync(controller, user, request, first);
                } catch (Exception error) {
                    throw new AssertionError(error);
                }
            });
            assertThat(providerStarted.await(2, TimeUnit.SECONDS)).isTrue();
            Future<?> secondTask = workers.submit(() -> {
                try {
                    invokeStreamAsync(controller, user, request, second);
                } catch (Exception error) {
                    throw new AssertionError(error);
                }
            });
            Thread.sleep(100);
            releaseProvider.countDown();
            firstTask.get(2, TimeUnit.SECONDS);
            secondTask.get(2, TimeUnit.SECONDS);

            assertThat(eventNames(first, 2)).containsExactly("start", "partial");
            assertThat(eventNames(second, 2)).containsExactly("start", "partial");
            verify(openAi, times(1)).streamResult(same(user), any(), any());
        } finally {
            releaseProvider.countDown();
            workers.shutdownNow();
            controller.destroy();
        }
    }

    @Test
    void unknownBusinessExceptionAfterCompleteIsRedactedInPersistError() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        AiChatController controller = new AiChatController(openAi, conversation, guard);
        SecurityUser user = new SecurityUser(503L, "student", "", "STUDENT", null, true);
        AiChatRequest request = request();
        AiChatResponse response = new AiChatResponse("完整回答", "model");
        response.setTurnId(request.getTurnId());
        doAnswer(invocation -> {
            invocation.<java.util.function.Consumer<AiChatResponse>>getArgument(4).accept(response);
            throw new BusinessException("jdbc:mysql://user:password@db/private");
        }).when(conversation).streamResult(same(user), same(request), any(), any(), any());
        SseEmitter emitter = mock(SseEmitter.class);

        invokeStreamAsync(controller, user, request, emitter);

        var events = org.mockito.ArgumentCaptor.forClass(SseEmitter.SseEventBuilder.class);
        verify(emitter, times(2)).send(events.capture());
        assertThat(eventNames(events.getAllValues())).containsExactly("complete", "persist_error");
        assertThat(events.getAllValues().get(1).build())
                .anySatisfy(item -> assertThat(item.getData()).isEqualTo(
                        Map.of("turnId", request.getTurnId(), "message", "AI 服务暂时不可用，请稍后重试")));
        verify(emitter).complete();
    }

    @Test
    void failedCompleteEventDoesNotMisreportPersistenceFailure() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        AiChatController controller = new AiChatController(openAi, conversation, guard);
        SecurityUser user = new SecurityUser(503L, "student", "", "STUDENT", null, true);
        AiChatRequest request = request();
        AiChatResponse response = new AiChatResponse("完整回答", "model");
        response.setTurnId(request.getTurnId());
        doAnswer(invocation -> {
            invocation.<java.util.function.Consumer<AiChatResponse>>getArgument(4).accept(response);
            throw new BusinessException("会话保存失败");
        }).when(conversation).streamResult(same(user), same(request), any(), any(), any());
        SseEmitter emitter = mock(SseEmitter.class);
        AtomicBoolean firstSend = new AtomicBoolean(true);
        List<SseEmitter.SseEventBuilder> successfulEvents = new ArrayList<>();
        doAnswer(invocation -> {
            SseEmitter.SseEventBuilder builder = invocation.getArgument(0);
            if (firstSend.getAndSet(false)) {
                throw new IllegalArgumentException("complete event failed");
            }
            successfulEvents.add(builder);
            return null;
        }).when(emitter).send(any(SseEmitter.SseEventBuilder.class));

        invokeStreamAsync(controller, user, request, emitter);

        verify(emitter, times(2)).send(any(SseEmitter.SseEventBuilder.class));
        assertThat(successfulEvents).hasSize(1);
        assertThat(successfulEvents.get(0).build())
                .anySatisfy(item -> assertThat(item.getData()).isEqualTo(
                        Map.of("message", "AI 服务暂时不可用，请稍后重试")));
        assertThat(eventNames(successfulEvents)).containsExactly("error");
        verify(emitter).complete();
    }

    @Test
    void authenticatedCompletionSendsCompleteThenPersistedWithTheSameTurnId() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        AiChatController controller = new AiChatController(openAi, conversation, guard);
        SecurityUser user = new SecurityUser(503L, "student", "", "STUDENT", null, true);
        AiChatRequest request = request();
        AiChatResponse response = new AiChatResponse("完整回答", "model");
        response.setTurnId(request.getTurnId());
        CountDownLatch persisted = new CountDownLatch(1);
        doAnswer(invocation -> {
            invocation.<java.util.function.Consumer<AiChatResponse>>getArgument(4).accept(response);
            persisted.countDown();
            return new AiChatStreamResult(response, true);
        }).when(conversation).streamResult(same(user), same(request), any(), any(), any());
        SseEmitter emitter = mock(SseEmitter.class);

        invokeStreamAsync(controller, user, request, emitter);

        assertThat(persisted.await(2, TimeUnit.SECONDS)).isTrue();
        var events = org.mockito.ArgumentCaptor.forClass(SseEmitter.SseEventBuilder.class);
        verify(emitter, timeout(2000).times(2)).send(events.capture());
        assertThat(eventNames(events.getAllValues())).containsExactly("complete", "persisted");
        assertThat(events.getAllValues().get(0).build())
                .anySatisfy(item -> assertThat(item.getData()).isSameAs(response));
        assertThat(events.getAllValues().get(1).build())
                .anySatisfy(item -> assertThat(item.getData()).isSameAs(response));
    }

    @Test
    void rejectsBlankTurnIdAtTheRealHttpValidationBoundary() throws Exception {
        validationMvc().perform(post("/ai/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"turnId\":\" \",\"message\":\"问题\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsOverlongTurnIdAtTheRealHttpValidationBoundary() throws Exception {
        String turnId = "x".repeat(65);
        validationMvc().perform(post("/ai/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"turnId\":\"" + turnId + "\",\"message\":\"问题\"}"))
                .andExpect(status().isBadRequest());
    }

    private MockMvc validationMvc() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        return MockMvcBuilders.standaloneSetup(
                        new AiChatController(mock(OpenAiChatService.class), mock(AiRequestGuard.class)))
                .setValidator(validator)
                .build();
    }

    private AiChatRequest request() {
        AiChatRequest request = new AiChatRequest();
        request.setMessage("科目一怎么复习？");
        request.setTurnId("turn-1");
        return request;
    }

    private void invokeStreamAsync(
            AiChatController controller,
            SecurityUser user,
            AiChatRequest request,
            SseEmitter emitter) throws Exception {
        Method method = AiChatController.class.getDeclaredMethod(
                "streamAsync", SecurityUser.class, AiChatRequest.class, SseEmitter.class);
        method.setAccessible(true);
        method.invoke(controller, user, request, emitter);
    }

    private void invokeLifecycleMethod(Method method, Object lifecycle, Object... arguments) {
        try {
            method.invoke(lifecycle, arguments);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private void assertCompleteThenLifecycleSignalDoesNotInterruptPersistence(
            Consumer<EmitterCallbacks> terminalSignal) throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        ScheduledExecutorService heartbeatExecutor = heartbeatExecutor();
        SseEmitter heartbeat = mock(SseEmitter.class);
        EmitterCallbacks callbacks = captureCallbacks(heartbeat);
        CountDownLatch terminal = terminalOnComplete(heartbeat);
        ExecutorService streamExecutor = daemonSingleThreadExecutor();
        AiChatController controller = new EmitterFactoryController(
                openAi, conversation, guard, heartbeatExecutor, streamExecutor, heartbeat);
        SecurityUser user = new SecurityUser(503L, "student", "", "STUDENT", null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        AiChatRequest request = request();
        AiChatResponse response = new AiChatResponse("完整回答", "model");
        response.setTurnId(request.getTurnId());
        CountDownLatch persistenceEntered = new CountDownLatch(1);
        CountDownLatch releasePersistence = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean(false);
        doAnswer(invocation -> {
            invocation.<Consumer<AiChatResponse>>getArgument(4).accept(response);
            persistenceEntered.countDown();
            try {
                assertThat(releasePersistence.await(2, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException ignored) {
                interrupted.set(true);
            }
            return new AiChatStreamResult(response, true);
        }).when(conversation).streamResult(same(user), same(request), any(), any(), any());

        controller.stream(request, null);
        assertThat(persistenceEntered.await(2, TimeUnit.SECONDS)).isTrue();
        terminalSignal.accept(callbacks);
        assertThat(interrupted).isFalse();
        releasePersistence.countDown();
        assertThat(terminal.await(2, TimeUnit.SECONDS)).isTrue();
        controller.destroy();
    }

    private List<String> eventNames(SseEmitter emitter, int count) throws IOException {
        var events = org.mockito.ArgumentCaptor.forClass(SseEmitter.SseEventBuilder.class);
        verify(emitter, timeout(2000).times(count)).send(events.capture());
        return eventNames(events.getAllValues());
    }

    private List<Map<?, ?>> eventData(SseEmitter emitter, int count) throws IOException {
        var events = org.mockito.ArgumentCaptor.forClass(SseEmitter.SseEventBuilder.class);
        verify(emitter, timeout(2000).times(count)).send(events.capture());
        List<Map<?, ?>> data = new ArrayList<>();
        for (SseEmitter.SseEventBuilder builder : events.getAllValues()) {
            Map<?, ?> eventData = builder.build().stream()
                    .map(item -> item.getData())
                    .filter(itemData -> itemData instanceof Map)
                    .map(itemData -> (Map<?, ?>) itemData)
                    .findFirst()
                    .orElseThrow();
            data.add(eventData);
        }
        return data;
    }

    private List<String> eventNames(List<SseEmitter.SseEventBuilder> events) {
        return events.stream().map(builder -> builder.build().stream()
                .map(item -> String.valueOf(item.getData()))
                .filter(data -> data.startsWith("event:"))
                .map(data -> data.substring("event:".length(), data.indexOf('\n')))
                .findFirst()
                .orElseThrow()).toList();
    }

    private ScheduledFuture<?> scheduledHeartbeat(ScheduledExecutorService executor) {
        var heartbeat = mock(ScheduledFuture.class);
        when(executor.scheduleAtFixedRate(any(Runnable.class), eq(15L), eq(15L), eq(TimeUnit.SECONDS)))
                .thenReturn(heartbeat);
        return heartbeat;
    }

    private ExecutorService daemonSingleThreadExecutor() {
        return Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "ai-test-stream");
            thread.setDaemon(true);
            return thread;
        });
    }

    private void assertProviderIsCancelled(Consumer<EmitterCallbacks> terminalSignal) throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        ScheduledExecutorService heartbeatExecutor = heartbeatExecutor();
        SseEmitter emitter = mock(SseEmitter.class);
        EmitterCallbacks callbacks = captureCallbacks(emitter);
        AiChatController controller = new EmitterFactoryController(
                openAi, mock(AiConversationChatService.class), mock(AiRequestGuard.class), heartbeatExecutor, emitter);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        doAnswer(invocation -> {
            entered.countDown();
            try {
                Thread.sleep(TimeUnit.SECONDS.toMillis(10));
            } catch (InterruptedException ignored) {
                interrupted.countDown();
            }
            return new AiChatStreamResult(new AiChatResponse("回答", "model"), true);
        }).when(openAi).streamResult(isNull(), any(), any());

        controller.stream(request(), null);
        assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
        terminalSignal.accept(callbacks);

        assertThat(interrupted.await(2, TimeUnit.SECONDS)).isTrue();
    }

    private ScheduledExecutorService heartbeatExecutor() {
        ScheduledExecutorService executor = mock(ScheduledExecutorService.class);
        org.mockito.Mockito.<ScheduledFuture<?>>when(executor.scheduleAtFixedRate(
                        any(Runnable.class), eq(15L), eq(15L), eq(TimeUnit.SECONDS)))
                .thenReturn(mock(ScheduledFuture.class));
        return executor;
    }

    private CountDownLatch terminalOnComplete(SseEmitter emitter) {
        CountDownLatch terminal = new CountDownLatch(1);
        doAnswer(invocation -> {
            terminal.countDown();
            return null;
        }).when(emitter).complete();
        return terminal;
    }

    private EmitterCallbacks captureCallbacks(SseEmitter emitter) {
        AtomicReference<Runnable> completion = new AtomicReference<>();
        AtomicReference<Runnable> timeout = new AtomicReference<>();
        AtomicReference<Consumer<Throwable>> error = new AtomicReference<>();
        doAnswer(invocation -> {
            completion.set(invocation.getArgument(0));
            return null;
        }).when(emitter).onCompletion(any(Runnable.class));
        doAnswer(invocation -> {
            timeout.set(invocation.getArgument(0));
            return null;
        }).when(emitter).onTimeout(any(Runnable.class));
        doAnswer(invocation -> {
            error.set(invocation.getArgument(0));
            return null;
        }).when(emitter).onError(any());
        return new EmitterCallbacks(completion, timeout, error);
    }

    private record EmitterCallbacks(
            AtomicReference<Runnable> completion,
            AtomicReference<Runnable> timeout,
            AtomicReference<Consumer<Throwable>> error) {
    }

    private static final class EmitterFactoryController extends AiChatController {
        private final SseEmitter emitter;

        private EmitterFactoryController(
                OpenAiChatService openAi,
                AiConversationChatService conversation,
                AiRequestGuard guard,
                ScheduledExecutorService heartbeatExecutor,
                SseEmitter emitter) {
            super(openAi, conversation, guard, heartbeatExecutor);
            this.emitter = emitter;
        }

        private EmitterFactoryController(
                OpenAiChatService openAi,
                AiConversationChatService conversation,
                AiRequestGuard guard,
                ScheduledExecutorService heartbeatExecutor,
                ExecutorService streamExecutor,
                SseEmitter emitter) {
            super(openAi, conversation, guard, heartbeatExecutor, streamExecutor);
            this.emitter = emitter;
        }

        private EmitterFactoryController(
                OpenAiChatService openAi,
                AiConversationChatService conversation,
                AiRequestGuard guard,
                HomeChatAgentService homeChatAgentService,
                HomeChatAgentProperties homeChatAgentProperties,
                ScheduledExecutorService heartbeatExecutor,
                SseEmitter emitter) {
            super(openAi, conversation, guard, homeChatAgentService, homeChatAgentProperties, heartbeatExecutor);
            this.emitter = emitter;
        }

        private EmitterFactoryController(
                OpenAiChatService openAi,
                AiConversationChatService conversation,
                AiRequestGuard guard,
                HomeChatAgentService homeChatAgentService,
                HomeChatAgentProperties homeChatAgentProperties,
                HomeChatSuggestionService suggestionService,
                AiConversationStore conversationStore,
                ScheduledExecutorService heartbeatExecutor,
                SseEmitter emitter) {
            super(openAi, conversation, guard, homeChatAgentService, homeChatAgentProperties,
                    suggestionService, conversationStore, heartbeatExecutor);
            this.emitter = emitter;
        }

        @Override
        SseEmitter createEmitter() {
            return emitter;
        }
    }

    @Test
    void routesStreamingToHomeChatAgentAndEmitsStatusDeltaCompleteWhenAgentEnabled() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        HomeChatAgentService agentService = mock(HomeChatAgentService.class);
        HomeChatAgentProperties props = new HomeChatAgentProperties();
        props.setAgentEnabled(true);
        SseEmitter emitter = mock(SseEmitter.class);
        CountDownLatch terminal = terminalOnComplete(emitter);
        AiChatController controller = new EmitterFactoryController(
                openAi, conversation, guard, agentService, props, heartbeatExecutor(), emitter);
        AiChatRequest request = request();

        doAnswer(inv -> {
            Consumer<String> onStatus = inv.getArgument(2);
            Consumer<String> onDelta = inv.getArgument(3);
            onStatus.accept("正在查询公开驾校与评分榜单…");
            onDelta.accept("武汉兰剑驾校评分 5.0 分。");
            AiChatResponse resp = new AiChatResponse("武汉兰剑驾校评分 5.0 分。", "deepseek-chat");
            resp.setTurnId(request.getTurnId());
            resp.setDataSources(List.of("公开驾校信息"));
            return new AiChatStreamResult(resp, true);
        }).when(agentService).streamResult(isNull(), same(request), any(), any());

        controller.stream(request, null);

        assertThat(terminal.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(eventNames(emitter, 3)).containsExactly("status", "delta", "complete");
        verify(openAi, never()).streamResult(any(), any(), any());
    }

    @Test
    void fallsBackCleanlyToLegacyOpenAiChatServiceWhenHomeChatAgentDisabled() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        HomeChatAgentService agentService = mock(HomeChatAgentService.class);
        HomeChatAgentProperties props = new HomeChatAgentProperties();
        props.setAgentEnabled(false);
        SseEmitter emitter = mock(SseEmitter.class);
        CountDownLatch terminal = terminalOnComplete(emitter);
        AiChatController controller = new EmitterFactoryController(
                openAi, conversation, guard, agentService, props, heartbeatExecutor(), emitter);
        AiChatRequest request = request();

        when(openAi.streamResult(isNull(), same(request), any()))
                .thenReturn(new AiChatStreamResult(new AiChatResponse("传统回答", "qwen-plus"), true));

        controller.stream(request, null);

        assertThat(terminal.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(eventNames(emitter, 1)).containsExactly("complete");
        verify(openAi).streamResult(isNull(), same(request), any());
        verify(agentService, never()).streamResult(any(), any(), any(), any());
    }

    @Test
    void routesAuthenticatedStreamingThroughConversationServiceWithStatusDeltaCompleteDataSourcesAndPersisted() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationService convService = mock(AiConversationService.class);
        AiConversationStore store = mock(AiConversationStore.class);
        HomeChatAgentService agentService = mock(HomeChatAgentService.class);
        HomeChatAgentProperties props = new HomeChatAgentProperties();
        props.setAgentEnabled(true);

        SecurityUser student = new SecurityUser(504L, "student", "", "STUDENT", 1L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(student, null, student.getAuthorities()));

        AiConversationChatService realConversation = new AiConversationChatService(
                openAi, convService, store, agentService, props);
        com.jiakao.ydt.entity.BizAiConversation createdConv = new com.jiakao.ydt.entity.BizAiConversation();
        createdConv.setId(88L);
        when(store.create(student)).thenReturn(createdConv);
        when(convService.historyForPrompt(student, 88L)).thenReturn(List.of());
        when(store.appendExchange(eq(student), eq(88L), any(), any(), any()))
                .thenReturn(new AiConversationStore.PersistedExchange(10L, 11L, "错题诊断"));

        doAnswer(inv -> {
            Consumer<String> onStatus = inv.getArgument(2);
            Consumer<String> onDelta = inv.getArgument(3);
            onStatus.accept("正在查询你的错题本记录…");
            onDelta.accept("你有3道错题。");
            AiChatResponse resp = new AiChatResponse("你有3道错题。", "deepseek-chat");
            resp.setDataSources(List.of("个人错题本"));
            return new AiChatStreamResult(resp, true);
        }).when(agentService).streamResult(same(student), any(AiChatRequest.class), any(), any());

        SseEmitter emitter = mock(SseEmitter.class);
        CountDownLatch terminal = terminalOnComplete(emitter);
        AiChatController controller = new EmitterFactoryController(
                openAi, realConversation, mock(AiRequestGuard.class), agentService, props, heartbeatExecutor(), emitter);

        AiChatRequest request = request();
        controller.stream(request, null);

        assertThat(terminal.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(eventNames(emitter, 5)).containsExactly("start", "status", "delta", "complete", "persisted");
        org.mockito.ArgumentCaptor<SseEmitter.SseEventBuilder> captor =
                org.mockito.ArgumentCaptor.forClass(SseEmitter.SseEventBuilder.class);
        verify(emitter, times(5)).send(captor.capture());
        boolean foundDataSources = captor.getAllValues().get(3).build().stream()
                .map(org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter.DataWithMediaType::getData)
                .filter(AiChatResponse.class::isInstance)
                .map(AiChatResponse.class::cast)
                .anyMatch(r -> r.getDataSources().contains("个人错题本"));
        assertThat(foundDataSources).isTrue();
        verify(openAi, never()).streamResult(any(), any(), any());
    }

    @Test
    void emitsSuggestionsAfterPersistedAndUpdatesStoreWhenAgentEnabled() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationService convService = mock(AiConversationService.class);
        AiConversationStore store = mock(AiConversationStore.class);
        HomeChatAgentService agentService = mock(HomeChatAgentService.class);
        HomeChatSuggestionService suggestionService = mock(HomeChatSuggestionService.class);
        HomeChatAgentProperties props = new HomeChatAgentProperties();
        props.setAgentEnabled(true);

        SecurityUser student = new SecurityUser(504L, "student", "", "STUDENT", 1L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(student, null, student.getAuthorities()));

        AiConversationChatService realConversation = new AiConversationChatService(
                openAi, convService, store, agentService, props);
        com.jiakao.ydt.entity.BizAiConversation createdConv = new com.jiakao.ydt.entity.BizAiConversation();
        createdConv.setId(88L);
        when(store.create(student)).thenReturn(createdConv);
        when(convService.historyForPrompt(student, 88L)).thenReturn(List.of());
        when(store.appendExchange(eq(student), eq(88L), any(), any(), any()))
                .thenReturn(new AiConversationStore.PersistedExchange(10L, 11L, "错题诊断"));
        List<String> expectedSuggestions = List.of("追问一错题解析", "追问二刷题计划", "追问三模拟考达标");
        when(suggestionService.generateFollowUps(same(student), any(), any(), any()))
                .thenReturn(expectedSuggestions);

        doAnswer(inv -> {
            Consumer<String> onStatus = inv.getArgument(2);
            Consumer<String> onDelta = inv.getArgument(3);
            onStatus.accept("正在查询你的错题本记录…");
            onDelta.accept("你有3道错题。");
            AiChatResponse resp = new AiChatResponse("你有3道错题。", "deepseek-chat");
            resp.setDataSources(List.of("个人错题本"));
            return new AiChatStreamResult(resp, true);
        }).when(agentService).streamResult(same(student), any(AiChatRequest.class), any(), any());

        SseEmitter emitter = mock(SseEmitter.class);
        CountDownLatch terminal = terminalOnComplete(emitter);
        AiChatController controller = new EmitterFactoryController(
                openAi, realConversation, mock(AiRequestGuard.class), agentService, props,
                suggestionService, store, heartbeatExecutor(), emitter);

        AiChatRequest request = request();
        controller.stream(request, null);

        assertThat(terminal.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(eventNames(emitter, 6)).containsExactly(
                "start", "status", "delta", "complete", "persisted", "suggestions");
        verify(store).updateAssistantSuggestions(student, 88L, 11L, expectedSuggestions);
    }

    @Test
    void suggestionPersistenceFailureDoesNotEmitErrorOrFailCompletedTurn() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationService convService = mock(AiConversationService.class);
        AiConversationStore store = mock(AiConversationStore.class);
        HomeChatAgentService agentService = mock(HomeChatAgentService.class);
        HomeChatSuggestionService suggestionService = mock(HomeChatSuggestionService.class);
        HomeChatAgentProperties props = new HomeChatAgentProperties();
        props.setAgentEnabled(true);

        SecurityUser student = new SecurityUser(504L, "student", "", "STUDENT", 1L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(student, null, student.getAuthorities()));

        AiConversationChatService realConversation = new AiConversationChatService(
                openAi, convService, store, agentService, props);
        com.jiakao.ydt.entity.BizAiConversation createdConv = new com.jiakao.ydt.entity.BizAiConversation();
        createdConv.setId(88L);
        when(store.create(student)).thenReturn(createdConv);
        when(convService.historyForPrompt(student, 88L)).thenReturn(List.of());
        when(store.appendExchange(eq(student), eq(88L), any(), any(), any()))
                .thenReturn(new AiConversationStore.PersistedExchange(10L, 11L, "错题诊断"));
        when(suggestionService.generateFollowUps(same(student), any(), any(), any()))
                .thenReturn(List.of("追问一测试文案", "追问二测试文案", "追问三测试文案"));
        when(store.updateAssistantSuggestions(any(), any(), any(), any()))
                .thenThrow(new RuntimeException("db write failed"));

        doAnswer(inv -> new AiChatStreamResult(new AiChatResponse("回答", "deepseek-chat"), true))
                .when(agentService).streamResult(same(student), any(AiChatRequest.class), any(), any());

        SseEmitter emitter = mock(SseEmitter.class);
        CountDownLatch terminal = terminalOnComplete(emitter);
        AiChatController controller = new EmitterFactoryController(
                openAi, realConversation, mock(AiRequestGuard.class), agentService, props,
                suggestionService, store, heartbeatExecutor(), emitter);

        controller.stream(request(), null);

        assertThat(terminal.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(eventNames(emitter, 4)).containsExactly("start", "complete", "persisted", "suggestions");
        verify(emitter).complete();
    }

    @Test
    void doesNotEmitSuggestionsWhenHomeChatAgentIsDisabled() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        HomeChatAgentService agentService = mock(HomeChatAgentService.class);
        HomeChatSuggestionService suggestionService = mock(HomeChatSuggestionService.class);
        HomeChatAgentProperties props = new HomeChatAgentProperties();
        props.setAgentEnabled(false);

        when(openAi.streamResult(isNull(), any(), any()))
                .thenReturn(new AiChatStreamResult(new AiChatResponse("传统回答", "qwen-plus"), true));

        SseEmitter emitter = mock(SseEmitter.class);
        CountDownLatch terminal = terminalOnComplete(emitter);
        AiChatController controller = new EmitterFactoryController(
                openAi, conversation, mock(AiRequestGuard.class), agentService, props,
                suggestionService, mock(AiConversationStore.class), heartbeatExecutor(), emitter);

        controller.stream(request(), null);

        assertThat(terminal.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(eventNames(emitter, 1)).containsExactly("complete");
        verify(suggestionService, never()).generateFollowUps(any(), any(), any(), any());
    }

    @Test
    void guestStreamingEmitsSuggestionsAfterCompleteWhenAgentEnabled() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        HomeChatAgentService agentService = mock(HomeChatAgentService.class);
        HomeChatSuggestionService suggestionService = mock(HomeChatSuggestionService.class);
        HomeChatAgentProperties props = new HomeChatAgentProperties();
        props.setAgentEnabled(true);

        doAnswer(inv -> {
            Consumer<String> onStatus = inv.getArgument(2);
            Consumer<String> onDelta = inv.getArgument(3);
            onStatus.accept("正在查询公开驾校与评分榜单…");
            onDelta.accept("武汉兰剑驾校评分 5.0 分。");
            AiChatResponse resp = new AiChatResponse("武汉兰剑驾校评分 5.0 分。", "qwen-plus");
            resp.setTurnId(inv.<AiChatRequest>getArgument(1).getTurnId());
            resp.setDataSources(List.of("公开驾校信息"));
            return new AiChatStreamResult(resp, true);
        }).when(agentService).streamResult(isNull(), any(), any(), any());
        when(suggestionService.generateFollowUps(isNull(), any(), any(), any()))
                .thenReturn(List.of("对比 C1 和 C2 费用", "查看驾校教练口碑", "报名需要什么材料"));

        SseEmitter emitter = mock(SseEmitter.class);
        CountDownLatch terminal = terminalOnComplete(emitter);
        AiChatController controller = new EmitterFactoryController(
                openAi, conversation, mock(AiRequestGuard.class), agentService, props,
                suggestionService, mock(AiConversationStore.class), heartbeatExecutor(), emitter);

        controller.stream(request(), null);

        assertThat(terminal.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(eventNames(emitter, 4)).containsExactly("status", "delta", "complete", "suggestions");
    }

    @Test
    void initialSuggestionsEndpointChecksGuardAndReturnsSuggestionsForGuestAndAuth() {
        AiRequestGuard guard = mock(AiRequestGuard.class);
        HomeChatSuggestionService suggestionService = mock(HomeChatSuggestionService.class);
        HomeChatAgentProperties props = new HomeChatAgentProperties();
        props.setAgentEnabled(false);
        when(suggestionService.initialSuggestions(isNull()))
                .thenReturn(new AiSuggestionsResponse("GUEST", List.of("武汉市哪家驾校评分最高？")));
        SecurityUser student = new SecurityUser(504L, "student", "", "STUDENT", 1L, true);
        when(suggestionService.initialSuggestions(same(student)))
                .thenReturn(new AiSuggestionsResponse("STUDENT", List.of("帮我分析高频错题")));

        AiChatController controller = new EmitterFactoryController(
                mock(OpenAiChatService.class),
                mock(AiConversationChatService.class),
                guard,
                mock(HomeChatAgentService.class),
                props,
                suggestionService,
                mock(AiConversationStore.class),
                heartbeatExecutor(),
                mock(SseEmitter.class));

        R<AiSuggestionsResponse> guestRes = controller.initialSuggestions(null);
        assertThat(guestRes.getData().roleCode()).isEqualTo("GUEST");
        assertThat(guestRes.getData().suggestions()).containsExactly("武汉市哪家驾校评分最高？");
        verify(guard).checkSuggestions(isNull(), isNull());

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(student, null, student.getAuthorities()));
        R<AiSuggestionsResponse> authRes = controller.initialSuggestions(null);
        assertThat(authRes.getData().roleCode()).isEqualTo("STUDENT");
        verify(guard).checkSuggestions(same(student), isNull());
    }

    @Test
    void replayedHistoryTurnEmitsStoredSuggestionsWithoutRegeneratingOrOverwritingDb() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        HomeChatAgentService agentService = mock(HomeChatAgentService.class);
        HomeChatSuggestionService suggestionService = mock(HomeChatSuggestionService.class);
        AiConversationStore store = mock(AiConversationStore.class);
        HomeChatAgentProperties props = new HomeChatAgentProperties();
        props.setAgentEnabled(true);

        SecurityUser student = new SecurityUser(504L, "student", "", "STUDENT", 1L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(student, null, student.getAuthorities()));

        AiChatResponse replayed = new AiChatResponse("历史回答", "history");
        replayed.setTurnId("turn-1");
        replayed.setConversationId(88L);
        replayed.setAssistantMessageId(11L);
        replayed.setDataSources(List.of("个人错题本"));
        replayed.setSuggestions(List.of("已落库追问一", "已落库追问二", "已落库追问三"));
        doAnswer(inv -> {
            inv.<Consumer<AiChatResponse>>getArgument(5).accept(replayed);
            return new AiChatStreamResult(replayed, true);
        }).when(conversation).streamResult(same(student), any(), any(), any(), any(), any());

        SseEmitter emitter = mock(SseEmitter.class);
        CountDownLatch terminal = terminalOnComplete(emitter);
        AiChatController controller = new EmitterFactoryController(
                openAi, conversation, mock(AiRequestGuard.class), agentService, props,
                suggestionService, store, heartbeatExecutor(), emitter);

        controller.stream(request(), null);

        assertThat(terminal.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(eventNames(emitter, 3)).containsExactly("complete", "persisted", "suggestions");
        verify(suggestionService, never()).generateFollowUps(any(), any(), any(), any());
        verify(store, never()).updateAssistantSuggestions(any(), any(), any(), any());
    }

    @Test
    void syncChatPopulatesSuggestionsWhenAgentEnabledAndSkipsRetryableOrDisabled() {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        HomeChatAgentService agentService = mock(HomeChatAgentService.class);
        HomeChatSuggestionService suggestionService = mock(HomeChatSuggestionService.class);
        AiConversationStore store = mock(AiConversationStore.class);
        HomeChatAgentProperties props = new HomeChatAgentProperties();
        props.setAgentEnabled(true);

        SecurityUser student = new SecurityUser(504L, "student", "", "STUDENT", 1L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(student, null, student.getAuthorities()));

        AiChatResponse fullResp = new AiChatResponse("你有 5 道错题。", "qwen-plus");
        fullResp.setConversationId(88L);
        fullResp.setAssistantMessageId(11L);
        fullResp.setDataSources(List.of("个人错题本"));
        when(conversation.chat(same(student), any())).thenReturn(fullResp);
        List<String> expected = List.of("解析最常错的 3 道题", "制定错题复习计划", "看看最近模拟考成绩");
        when(suggestionService.generateFollowUps(same(student), any(), any(), any())).thenReturn(expected);

        AiChatController controller = new EmitterFactoryController(
                openAi, conversation, mock(AiRequestGuard.class), agentService, props,
                suggestionService, store, heartbeatExecutor(), mock(SseEmitter.class));

        R<AiChatResponse> res = controller.chat(request(), null);
        assertThat(res.getData().getSuggestions()).containsExactlyElementsOf(expected);
        verify(store).updateAssistantSuggestions(student, 88L, 11L, expected);

        // Retryable partial sync response must not trigger suggestion generation
        AiChatResponse partialResp = new AiChatResponse("半截", "qwen-plus");
        partialResp.setRetryable(true);
        when(conversation.chat(same(student), any())).thenReturn(partialResp);
        R<AiChatResponse> partialRes = controller.chat(request(), null);
        assertThat(partialRes.getData().getSuggestions()).isEmpty();
        verify(suggestionService, times(1)).generateFollowUps(any(), any(), any(), any());
    }
}
