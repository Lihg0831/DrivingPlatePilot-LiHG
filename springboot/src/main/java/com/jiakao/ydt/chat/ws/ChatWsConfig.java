package com.jiakao.ydt.chat.ws;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebSocket
public class ChatWsConfig implements WebSocketConfigurer {

    private static final List<String> DEFAULT_LOCAL_ORIGINS = List.of(
            "http://localhost:5173",
            "http://127.0.0.1:5173",
            "http://localhost:80",
            "http://localhost"
    );

    private final ChatWebSocketHandler chatWebSocketHandler;
    private final ChatWsHandshakeInterceptor handshakeInterceptor;
    private final String corsAllowedOrigins;

    @Autowired
    public ChatWsConfig(
            ChatWebSocketHandler chatWebSocketHandler,
            ChatWsHandshakeInterceptor handshakeInterceptor,
            @Value("${app.cors.allowed-origins:}") String corsAllowedOrigins) {
        this.chatWebSocketHandler = chatWebSocketHandler;
        this.handshakeInterceptor = handshakeInterceptor;
        this.corsAllowedOrigins = corsAllowedOrigins == null ? "" : corsAllowedOrigins;
    }

    public ChatWsConfig(
            ChatWebSocketHandler chatWebSocketHandler,
            ChatWsHandshakeInterceptor handshakeInterceptor) {
        this(chatWebSocketHandler, handshakeInterceptor, "");
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        List<String> origins = Arrays.stream(corsAllowedOrigins.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty() && !"*".equals(s))
                .toList();
        if (origins.isEmpty()) {
            origins = DEFAULT_LOCAL_ORIGINS;
        }
        registry.addHandler(chatWebSocketHandler, "/ws/chat")
                .addInterceptors(handshakeInterceptor)
                .setAllowedOrigins(origins.toArray(String[]::new));
    }
}
