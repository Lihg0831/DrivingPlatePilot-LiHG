package com.jiakao.ydt.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Storage and retrieval settings for the driving knowledge base.
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "rag")
public class RagProperties {

    private String collection = "ydt_driving_knowledge";
    private int topK = 5;
    // DashScope text-embedding-v4 + Milvus COSINE scores in this knowledge
    // base are typically around 0.29-0.36 for valid Chinese driving queries.
    // Keep a calibrated floor so useful evidence is not discarded while
    // clearly weak hits remain excluded.
    private float minScore = 0.25f;
    private int contentMaxLength = 8192;
    private Index index = new Index();

    @Getter
    @Setter
    public static class Index {
        private int nlist = 128;
    }
}
