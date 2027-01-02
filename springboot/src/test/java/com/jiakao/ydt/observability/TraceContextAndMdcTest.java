package com.jiakao.ydt.observability;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.runtime.AgentModelInvoker;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.service.ChatStateStore;
import com.jiakao.ydt.chat.ws.ChatRealtimeBroadcaster;
import com.jiakao.ydt.chat.ws.ChatWebSocketHandler;
import com.jiakao.ydt.chat.ws.ChatWsHandshakeInterceptor;
import com.jiakao.ydt.chat.ws.ChatWsSessionRegistry;
import com.jiakao.ydt.chat.ws.ChatWsTicketService;
import com.jiakao.ydt.common.Roles;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;

import java.net.URI;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TraceContextAndMdcTest {

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void filterGeneratesTraceIdSetsHeaderAndClearsMdc() throws Exception {
        TraceContextFilter filter = new TraceContextFilter();
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/schools/public/list");
        MockHttpServletResponse res = new MockHttpServletResponse();
        AtomicReference<String> observedMdc = new AtomicReference<>();

        FilterChain chain = (request, response) -> observedMdc.set(MDC.get(TraceMdcSupport.TRACE_ID_KEY));
        filter.doFilter(req, res, chain);

        assertThat(observedMdc.get()).isNotBlank().hasSize(32);
        assertThat(res.getHeader(TraceMdcSupport.TRACE_ID_HEADER)).isEqualTo(observedMdc.get());
        assertThat(MDC.get(TraceMdcSupport.TRACE_ID_KEY)).isNull();
    }

    @Test
    void filterAcceptsValidIncomingTraceIdAndReplacesUnsafeHeader() throws Exception {
        TraceContextFilter filter = new TraceContextFilter();

        MockHttpServletRequest validReq = new MockHttpServletRequest("GET", "/api/schools/public/list");
        validReq.addHeader(TraceMdcSupport.TRACE_ID_HEADER, "trace-req-001");
        MockHttpServletResponse validRes = new MockHttpServletResponse();
        AtomicReference<String> validObserved = new AtomicReference<>();
        filter.doFilter(validReq, validRes, (r, s) -> validObserved.set(MDC.get(TraceMdcSupport.TRACE_ID_KEY)));
        assertThat(validObserved.get()).isEqualTo("trace-req-001");
        assertThat(validRes.getHeader(TraceMdcSupport.TRACE_ID_HEADER)).isEqualTo("trace-req-001");

        MockHttpServletRequest badReq = new MockHttpServletRequest("GET", "/api/schools/public/list");
        badReq.addHeader(TraceMdcSupport.TRACE_ID_HEADER, "bad\r\ninjection");
        MockHttpServletResponse badRes = new MockHttpServletResponse();
        AtomicReference<String> badObserved = new AtomicReference<>();
        filter.doFilter(badReq, badRes, (r, s) -> badObserved.set(MDC.get(TraceMdcSupport.TRACE_ID_KEY)));
        assertThat(badObserved.get()).isNotBlank().doesNotContain("\r", "\n");
        assertThat(badRes.getHeader(TraceMdcSupport.TRACE_ID_HEADER)).isEqualTo(badObserved.get());
    }

    @Test
    void wrapAndAsyncConfigPropagateTraceIdAcrossThreadsWithoutLeaking() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            MDC.put(TraceMdcSupport.TRACE_ID_KEY, "trace-parent-888");
            AtomicReference<String> workerSeen = new AtomicReference<>();
            CompletableFuture<String> future = CompletableFuture.supplyAsync(
                    TraceMdcSupport.wrapSupplier(() -> {
                        workerSeen.set(MDC.get(TraceMdcSupport.TRACE_ID_KEY));
                        return "ok";
                    }),
                    pool);
            assertThat(future.get(5, TimeUnit.SECONDS)).isEqualTo("ok");
            assertThat(workerSeen.get()).isEqualTo("trace-parent-888");

            // Next bare task on the same worker thread must see clean MDC
            String leaked = pool.submit(() -> MDC.get(TraceMdcSupport.TRACE_ID_KEY)).get(5, TimeUnit.SECONDS);
            assertThat(leaked).isNull();
        } finally {
            pool.shutdownNow();
        }

        AsyncConfig asyncConfig = new AsyncConfig();
        ThreadPoolTaskExecutor executor = (ThreadPoolTaskExecutor) asyncConfig.getAsyncExecutor();
        try {
            MDC.put(TraceMdcSupport.TRACE_ID_KEY, "trace-async-999");
            AtomicReference<String> asyncSeen = new AtomicReference<>();
            CompletableFuture<Void> asyncDone = new CompletableFuture<>();
            executor.execute(() -> {
                asyncSeen.set(MDC.get(TraceMdcSupport.TRACE_ID_KEY));
                asyncDone.complete(null);
            });
            asyncDone.get(5, TimeUnit.SECONDS);
            assertThat(asyncSeen.get()).isEqualTo("trace-async-999");
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void wrapCallableAndDeadlineAwareInvokerPropagateAndRestoreTraceId() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            MDC.put(TraceMdcSupport.TRACE_ID_KEY, "trace-callable-777");
            String observed = pool.submit(TraceMdcSupport.wrapCallable(
                    () -> MDC.get(TraceMdcSupport.TRACE_ID_KEY))).get(5, TimeUnit.SECONDS);
            assertThat(observed).isEqualTo("trace-callable-777");

            String after = pool.submit(() -> MDC.get(TraceMdcSupport.TRACE_ID_KEY)).get(5, TimeUnit.SECONDS);
            assertThat(after).isNull();
        } finally {
            pool.shutdownNow();
            MDC.clear();
        }

        AtomicReference<String> invokerSeen = new AtomicReference<>();
        ChatModel delegate = mock(ChatModel.class);
        when(delegate.call(any(Prompt.class))).thenAnswer(inv -> {
            invokerSeen.set(MDC.get(TraceMdcSupport.TRACE_ID_KEY));
            return new ChatResponse(List.of(new Generation(new AssistantMessage("ok"))));
        });
        MDC.put(TraceMdcSupport.TRACE_ID_KEY, "trace-invoker-555");
        try {
            AgentModelInvoker.DEADLINE_AWARE.invoke(
                    "student-v2", "l2_author", delegate, new Prompt("hi"),
                    Duration.ofSeconds(5), Duration.ofSeconds(5));
            assertThat(invokerSeen.get()).isEqualTo("trace-invoker-555");
        } finally {
            MDC.clear();
        }
    }

    @Test
    void websocketHandshakeAndHandlerPropagateAndRestoreTraceIdMdc() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        ChatWsTicketService ticketService = new ChatWsTicketService(new ChatStateStore(), objectMapper);
        ChatIdentity student = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        String ticket = ticketService.issueTicket(student).ticket();

        ChatWsHandshakeInterceptor interceptor = new ChatWsHandshakeInterceptor(ticketService);
        ServerHttpRequest req = mock(ServerHttpRequest.class);
        ServerHttpResponse res = mock(ServerHttpResponse.class);
        WebSocketHandler wsHandler = mock(WebSocketHandler.class);
        HttpHeaders headers = new HttpHeaders();
        headers.add(TraceMdcSupport.TRACE_ID_HEADER, "ws-trace-123456");
        when(req.getURI()).thenReturn(URI.create("ws://localhost:8080/api/ws/chat?ticket=" + ticket));
        when(req.getHeaders()).thenReturn(headers);

        Map<String, Object> attrs = new HashMap<>();
        assertThat(interceptor.beforeHandshake(req, res, wsHandler, attrs)).isTrue();
        assertThat(attrs.get(ChatWsHandshakeInterceptor.ATTR_TRACE_ID)).isEqualTo("ws-trace-123456");

        ChatWsSessionRegistry registry = new ChatWsSessionRegistry(objectMapper, 0L);
        BizChatParticipantMapper participantMapper = mock(BizChatParticipantMapper.class);
        ChatRealtimeBroadcaster broadcaster = new ChatRealtimeBroadcaster(registry, participantMapper);
        ChatWebSocketHandler handler = new ChatWebSocketHandler(
                registry, broadcaster, participantMapper, objectMapper, (com.jiakao.ydt.chat.ws.ChatReadMarker) null);

        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("ws-1");
        when(session.getAttributes()).thenReturn(attrs);
        when(session.isOpen()).thenReturn(true);

        AtomicReference<String> seenOnSend = new AtomicReference<>();
        doAnswer(invocation -> {
            seenOnSend.set(MDC.get(TraceMdcSupport.TRACE_ID_KEY));
            return null;
        }).when(session).sendMessage(any(TextMessage.class));

        handler.afterConnectionEstablished(session);
        assertThat(seenOnSend.get()).isEqualTo("ws-trace-123456");
        assertThat(MDC.get(TraceMdcSupport.TRACE_ID_KEY)).isNull();

        seenOnSend.set(null);
        handler.handleMessage(session, new TextMessage("{\"type\":\"PING\"}"));
        assertThat(seenOnSend.get()).isEqualTo("ws-trace-123456");
        assertThat(MDC.get(TraceMdcSupport.TRACE_ID_KEY)).isNull();

        handler.afterConnectionClosed(session, CloseStatus.NORMAL);
        assertThat(MDC.get(TraceMdcSupport.TRACE_ID_KEY)).isNull();
        registry.shutdown();
    }
}
