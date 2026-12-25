package com.jiakao.ydt.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.model.ChatWsFrame;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.chat.service.ChatStateStore;
import com.jiakao.ydt.chat.ws.ChatRealtimeBroadcaster;
import com.jiakao.ydt.chat.ws.ChatWebSocketHandler;
import com.jiakao.ydt.chat.ws.ChatWsHandshakeInterceptor;
import com.jiakao.ydt.chat.ws.ChatWsSessionRegistry;
import com.jiakao.ydt.chat.ws.ChatWsTicketService;
import com.jiakao.ydt.common.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;

import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ChatWebSocketTicketAndRegistryTest {

    private ObjectMapper objectMapper;
    private ChatStateStore stateStore;
    private ChatWsTicketService ticketService;
    private ChatWsSessionRegistry registry;
    private ChatRealtimeBroadcaster broadcaster;
    private BizChatParticipantMapper participantMapper;
    private ChatWebSocketHandler handler;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        stateStore = new ChatStateStore();
        ticketService = new ChatWsTicketService(stateStore, objectMapper);
        registry = new ChatWsSessionRegistry(objectMapper, 0L); // 0ms grace for deterministic unit tests
        broadcaster = new ChatRealtimeBroadcaster(registry, participantMapper = mock(BizChatParticipantMapper.class));
        handler = new ChatWebSocketHandler(registry, broadcaster, participantMapper, objectMapper,
                (com.jiakao.ydt.chat.ws.ChatReadMarker) null);
    }

    @AfterEach
    void tearDown() {
        registry.shutdown();
    }

    @Test
    void oneTimeTicketSucceedsOnceAndRejectsReplayOrMissing() {
        ChatIdentity student = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        var vo = ticketService.issueTicket(student);
        assertThat(vo.ticket()).isNotBlank();
        assertThat(vo.expiresInSec()).isEqualTo(30);
        assertThat(vo.wsPath()).isEqualTo("/api/ws/chat");

        var first = ticketService.consumeTicket(vo.ticket());
        assertThat(first).isPresent();
        assertThat(first.get().identityKey()).isEqualTo("USER:10");

        // Replay must fail
        assertThat(ticketService.consumeTicket(vo.ticket())).isEmpty();
        assertThat(ticketService.consumeTicket("forged-ticket")).isEmpty();
    }

    @Test
    void handshakeInterceptorRejectsMissingOrInvalidTicketAndAttachesIdentity() {
        ChatWsHandshakeInterceptor interceptor = new ChatWsHandshakeInterceptor(ticketService);
        ServerHttpRequest badReq = mock(ServerHttpRequest.class);
        ServerHttpResponse res = mock(ServerHttpResponse.class);
        WebSocketHandler wsHandler = mock(WebSocketHandler.class);
        when(badReq.getURI()).thenReturn(URI.create("ws://localhost:8080/api/ws/chat?ticket=bad"));
        Map<String, Object> attrs = new HashMap<>();

        assertThat(interceptor.beforeHandshake(badReq, res, wsHandler, attrs)).isFalse();

        ChatIdentity guest = ChatIdentity.guest(5L, "访客#1234");
        String ticket = ticketService.issueTicket(guest).ticket();
        ServerHttpRequest okReq = mock(ServerHttpRequest.class);
        when(okReq.getURI()).thenReturn(URI.create("ws://localhost:8080/api/ws/chat?ticket=" + ticket));
        assertThat(interceptor.beforeHandshake(okReq, res, wsHandler, attrs)).isTrue();
        assertThat(attrs.get(ChatWsHandshakeInterceptor.ATTR_IDENTITY)).isEqualTo(guest);
    }

    @Test
    void registrySupportsMultiTabBroadcastAndImmediateEvictionOnUserDisable() throws Exception {
        ChatIdentity coach = ChatIdentity.user(30L, Roles.COACH, 1L, "张教练");
        WebSocketSession tab1 = mockSession("s1", coach);
        WebSocketSession tab2 = mockSession("s2", coach);

        registry.register(coach, tab1);
        registry.register(coach, tab2);
        assertThat(registry.isOnline("USER:30")).isTrue();

        broadcaster.sendToIdentity("USER:30", ChatWsFrame.of("PONG", null, Map.of("ok", true)));
        verify(tab1, times(1)).sendMessage(any(TextMessage.class));
        verify(tab2, times(1)).sendMessage(any(TextMessage.class));

        registry.evictIdentity("USER:30", "账号已停用");
        verify(tab1).close(any(CloseStatus.class));
        verify(tab2).close(any(CloseStatus.class));
        assertThat(registry.isOnline("USER:30")).isFalse();
    }

    @Test
    void handlerRespondsToPingAndRelaysTypingOnlyToAuthorizedMembers() throws Exception {
        ChatIdentity student = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        ChatIdentity coach = ChatIdentity.user(30L, Roles.COACH, 1L, "张教练");
        WebSocketSession stuSession = mockSession("s-stu", student);
        WebSocketSession coachSession = mockSession("s-coach", coach);
        registry.register(student, stuSession);
        registry.register(coach, coachSession);

        // PING -> PONG
        handler.handleMessage(stuSession, new TextMessage("{\"type\":\"PING\"}"));
        verify(stuSession, times(1)).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("\"PONG\"")));

        // TYPING_START in conv 500 where both student and coach are active members
        BizChatParticipant p1 = activePart(500L, 10L);
        BizChatParticipant p2 = activePart(500L, 30L);
        when(participantMapper.selectList(any())).thenReturn(List.of(p1, p2));

        handler.handleMessage(stuSession, new TextMessage("{\"type\":\"TYPING_START\",\"convId\":500}"));
        verify(coachSession, times(1)).sendMessage(argThat((TextMessage m) -> m.getPayload().contains("\"TYPING\"")));
    }

    private static WebSocketSession mockSession(String id, ChatIdentity identity) {
        WebSocketSession s = mock(WebSocketSession.class);
        Map<String, Object> attrs = new HashMap<>();
        attrs.put(ChatWsHandshakeInterceptor.ATTR_IDENTITY, identity);
        when(s.getId()).thenReturn(id);
        when(s.getAttributes()).thenReturn(attrs);
        when(s.isOpen()).thenReturn(true);
        return s;
    }

    private static BizChatParticipant activePart(Long convId, Long userId) {
        BizChatParticipant p = new BizChatParticipant();
        p.setConversationId(convId);
        p.setIdentityType(ParticipantType.USER.name());
        p.setUserId(userId);
        p.setGuestSessionId(0L);
        p.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);
        return p;
    }
}
