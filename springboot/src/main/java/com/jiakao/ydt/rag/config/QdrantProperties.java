package com.jiakao.ydt.rag.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Connection settings for the lightweight Qdrant vector store.
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "qdrant")
public class QdrantProperties {

    private String host = "localhost";
    private int port = 6333;
    private String apiKey = "";
    private boolean useTls = false;
    private long timeoutMs = 5000L;

    public String baseUrl() {
        String scheme = useTls ? "https" : "http";
        String safeHost = (host == null || host.isBlank()) ? "localhost" : host.trim();
        int safePort = port > 0 ? port : 6333;
        return scheme + "://" + safeHost + ":" + safePort;
    }
}
