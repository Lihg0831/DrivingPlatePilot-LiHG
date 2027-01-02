package com.jiakao.ydt.chat.ws;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.model.ChatWsFrame;
import com.jiakao.ydt.observability.TraceMdcSupport;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Slf4j
@Component
public class ChatWebSocketHandler extends TextWebSocketHandler {

    private final ChatWsSessionRegistry sessionRegistry;
    private final ChatRealtimeBroadcaster broadcaster;
    private final BizChatParticipantMapper participantMapper;
    private final ObjectMapper objectMapper;
    private final ChatReadMarker readMarker;

    @Autowired
    public ChatWebSocketHandler(
            ChatWsSessionRegistry sessionRegistry,
            ChatRealtimeBroadcaster broadcaster,
            BizChatParticipantMapper participantMapper,
            ObjectMapper objectMapper,
            ObjectProvider<ChatReadMarker> readMarkerProvider) {
        this(sessionRegistry, broadcaster, participantMapper, objectMapper,
                readMarkerProvider == null ? null : readMarkerProvider.getIfAvailable());
    }

    public ChatWebSocketHandler(
            ChatWsSessionRegistry sessionRegistry,
            ChatRealtimeBroadcaster broadcaster,
            BizChatParticipantMapper participantMapper,
            ObjectMapper objectMapper,
            ChatReadMarker readMarker) {
        this.sessionRegistry = sessionRegistry;
        this.broadcaster = broadcaster;
        this.participantMapper = participantMapper;
        this.objectMapper = objectMapper;
        this.readMarker = readMarker;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        ChatIdentity identity = extractIdentity(session);
        if (identity == null) {
            return;
        }
        String prevTrace = bindSessionTrace(session);
        try {
            boolean becameOnline = sessionRegistry.register(identity, session);
            sessionRegistry.sendToSession(session, ChatWsFrame.of("CONNECTED", null, Map.of(
                    "identityKey", identity.identityKey(),
                    "displayName", identity.displayName(),
                    "roleCode", identity.roleCode(),
                    "serverTime", LocalDateTime.now().toString()
            )));
            if (becameOnline) {
                broadcastPresence(identity, true);
            }
        } finally {
            restoreTrace(prevTrace);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        ChatIdentity identity = extractIdentity(session);
        if (identity == null || message == null || message.getPayload().isBlank()) {
            return;
        }
        String prevTrace = bindSessionTrace(session);
        try {
            JsonNode root = objectMapper.readTree(message.getPayload());
            String type = root.path("type").asText("");
            String reqId = root.hasNonNull("reqId") ? root.get("reqId").asText() : null;
            Long convId = root.hasNonNull("convId") ? root.get("convId").asLong() : null;

            switch (type) {
                case "PING" -> sessionRegistry.sendToSession(session,
                        ChatWsFrame.reply("PONG", reqId, null, Map.of("ts", System.currentTimeMillis())));
                case "TYPING_START" -> relayTyping(identity, convId, true);
                case "TYPING_STOP" -> relayTyping(identity, convId, false);
                case "MARK_READ" -> {
                    if (readMarker != null && convId != null) {
                        Long lastReadMsgId = root.path("data").hasNonNull("lastReadMsgId")
                                ? root.path("data").get("lastReadMsgId").asLong()
                                : null;
                        readMarker.markReadFromWs(identity, convId, lastReadMsgId);
                    }
                }
                default -> log.debug("chat_ws_unknown_frame type={} identity={}", type, identity.identityKey());
            }
        } catch (Exception ex) {
            log.debug("chat_ws_handle_message_error identity={} err={}", identity.identityKey(), ex.getMessage());
        } finally {
            restoreTrace(prevTrace);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        ChatIdentity identity = extractIdentity(session);
        if (identity == null) {
            return;
        }
        String prevTrace = bindSessionTrace(session);
        try {
            sessionRegistry.unregister(identity, session, offlineKey -> broadcastPresence(identity, false));
        } finally {
            restoreTrace(prevTrace);
        }
    }

    private void relayTyping(ChatIdentity sender, Long convId, boolean active) {
        if (convId == null) {
            return;
        }
        List<BizChatParticipant> activeMembers = participantMapper.selectList(new LambdaQueryWrapper<BizChatParticipant>()
                .eq(BizChatParticipant::getConversationId, convId)
                .eq(BizChatParticipant::getMembershipStatus, ChatConstants.MEMBERSHIP_ACTIVE));
        if (activeMembers.isEmpty() || activeMembers.size() > 20) {
            return;
        }
        String senderKey = sender.identityKey();
        boolean isMember = activeMembers.stream()
                .anyMatch(p -> senderKey.equals(ChatRealtimeBroadcaster.toIdentityKey(p)));
        if (!isMember) {
            return;
        }
        Set<String> targets = new LinkedHashSet<>();
        for (BizChatParticipant p : activeMembers) {
            String key = ChatRealtimeBroadcaster.toIdentityKey(p);
            if (!senderKey.equals(key)) {
                targets.add(key);
            }
        }
        broadcaster.broadcastToIdentities(targets, ChatWsFrame.of("TYPING", convId, Map.of(
                "identityKey", senderKey,
                "senderName", sender.displayName(),
                "active", active
        )));
    }

    private void broadcastPresence(ChatIdentity identity, boolean online) {
        try {
            LambdaQueryWrapper<BizChatParticipant> q = new LambdaQueryWrapper<BizChatParticipant>()
                    .eq(BizChatParticipant::getIdentityType, identity.type().name())
                    .eq(BizChatParticipant::getMembershipStatus, ChatConstants.MEMBERSHIP_ACTIVE);
            if (identity.isUser()) {
                q.eq(BizChatParticipant::getUserId, identity.userId());
            } else {
                q.eq(BizChatParticipant::getGuestSessionId, identity.guestSessionId());
            }
            List<BizChatParticipant> myParts = participantMapper.selectList(q);
            Set<String> peerKeys = new LinkedHashSet<>();
            String myKey = identity.identityKey();
            for (BizChatParticipant mp : myParts) {
                for (String key : broadcaster.activeIdentityKeys(mp.getConversationId())) {
                    if (!myKey.equals(key)) {
                        peerKeys.add(key);
                    }
                }
            }
            if (!peerKeys.isEmpty()) {
                broadcaster.broadcastToIdentities(peerKeys, ChatWsFrame.of("PRESENCE_CHANGED", null, Map.of(
                        "identityKey", myKey,
                        "online", online,
                        "lastSeenAt", LocalDateTime.now().toString()
                )));
            }
        } catch (RuntimeException ex) {
            log.debug("chat_ws_presence_broadcast_error key={} err={}", identity.identityKey(), ex.getMessage());
        }
    }

    private static ChatIdentity extractIdentity(WebSocketSession session) {
        if (session == null) {
            return null;
        }
        Object attr = session.getAttributes().get(ChatWsHandshakeInterceptor.ATTR_IDENTITY);
        return attr instanceof ChatIdentity ci ? ci : null;
    }

    private static String bindSessionTrace(WebSocketSession session) {
        String previous = MDC.get(TraceMdcSupport.TRACE_ID_KEY);
        if (session != null && session.getAttributes() != null) {
            Object attr = session.getAttributes().get(ChatWsHandshakeInterceptor.ATTR_TRACE_ID);
            if (attr instanceof String traceId && !traceId.isBlank()) {
                MDC.put(TraceMdcSupport.TRACE_ID_KEY, traceId);
            }
        }
        return previous;
    }

    private static void restoreTrace(String previous) {
        if (previous == null) {
            MDC.remove(TraceMdcSupport.TRACE_ID_KEY);
        } else {
            MDC.put(TraceMdcSupport.TRACE_ID_KEY, previous);
        }
    }
}
