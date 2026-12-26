package com.jiakao.ydt.chat.ws;

import com.jiakao.ydt.chat.model.ChatIdentity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;
import java.util.Optional;

@Slf4j
@Component
@RequiredArgsConstructor
public class ChatWsHandshakeInterceptor implements HandshakeInterceptor {

    public static final String ATTR_IDENTITY = "chat.identity";

    private final ChatWsTicketService ticketService;

    @Override
    public boolean beforeHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Map<String, Object> attributes) {
        if (request == null || request.getURI() == null) {
            reject(response);
            return false;
        }
        MultiValueMap<String, String> params = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams();
        String ticket = params.getFirst("ticket");
        Optional<ChatIdentity> identityOpt = ticketService.consumeTicket(ticket);
        if (identityOpt.isEmpty()) {
            reject(response);
            return false;
        }
        attributes.put(ATTR_IDENTITY, identityOpt.get());
        return true;
    }

    @Override
    public void afterHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Exception exception) {
        // No-op
    }

    private void reject(ServerHttpResponse response) {
        if (response != null) {
            try {
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
            } catch (RuntimeException ignored) {
            }
        }
    }
}
