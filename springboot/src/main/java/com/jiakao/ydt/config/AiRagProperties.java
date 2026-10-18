package com.jiakao.ydt.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Runtime controls for the in-process RAG feature.
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "ai.rag")
public class AiRagProperties {

    private boolean enabled = false;
    private int vectorDimension = 1024;
    private int embeddingBatchSize = 10;
    private int maxTopK = 20;
    private int maxQueryChars = 2000;
    private int maxContextChars = 12000;
}
