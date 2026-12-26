package com.jiakao.ydt.chat.ws;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.chat.dto.WsTicketVO;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.service.ChatStateStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChatWsTicketService {

    public static final int TICKET_TTL_SECONDS = 30;
    public static final String WS_PATH = "/api/ws/chat";
    private static final String KEY_PREFIX = "chat:ws:ticket:";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final ChatStateStore stateStore;
    private final ObjectMapper objectMapper;

    public WsTicketVO issueTicket(ChatIdentity identity) {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        try {
            String json = objectMapper.writeValueAsString(identity);
            stateStore.putWithTtl(KEY_PREFIX + ticket, json, Duration.ofSeconds(TICKET_TTL_SECONDS));
            return new WsTicketVO(ticket, TICKET_TTL_SECONDS, WS_PATH);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("序列化 WebSocket Ticket 失败", e);
        }
    }

    public Optional<ChatIdentity> consumeTicket(String ticket) {
        if (ticket == null || ticket.isBlank() || ticket.length() > 128) {
            return Optional.empty();
        }
        Optional<String> raw = stateStore.getAndDelete(KEY_PREFIX + ticket.trim());
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(raw.get(), ChatIdentity.class));
        } catch (JsonProcessingException ex) {
            log.warn("chat_ws_ticket_deserialize_failed error={}", ex.getMessage());
            return Optional.empty();
        }
    }
}
