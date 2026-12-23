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
    private String docCollection = "ydt_driving_documents";
    private int topK = 5;
    // DashScope text-embedding-v4 + Milvus COSINE scores in this knowledge
    // base are typically around 0.29-0.36 for valid Chinese driving queries.
    // Keep a calibrated floor so useful evidence is not discarded while
    // clearly weak hits remain excluded.
    private float minScore = 0.25f;
    private int contentMaxLength = 8192;
    private Index index = new Index();
    private Document document = new Document();

    @Getter
    @Setter
    public static class Index {
        private int nlist = 128;
    }

    @Getter
    @Setter
    public static class Document {
        private int maxFileSizeMb = 10;
        private int maxExtractedChars = 500_000;
        private int maxChunksPerDoc = 500;
        private Chunk chunk = new Chunk();
    }

    @Getter
    @Setter
    public static class Chunk {
        private int maxSize = 800;
        private int overlap = 100;
    }
}
