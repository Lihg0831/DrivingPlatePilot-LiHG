package com.jiakao.ydt.rag.service;

import com.alibaba.dashscope.embeddings.TextEmbedding;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.MilvusProperties;
import com.jiakao.ydt.config.RagProperties;
import io.milvus.client.MilvusServiceClient;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class RagExternalClientLazyTest {

    @Test
    void externalSdkFactoriesAreNotCalledDuringAdapterConstruction() {
        AtomicInteger embeddingCreations = new AtomicInteger();
        AtomicInteger milvusCreations = new AtomicInteger();

        new DashScopeEmbeddingClient(
                new AiRagProperties(),
                "",
                "text-embedding-v4",
                () -> {
                    embeddingCreations.incrementAndGet();
                    return null;
                });
        new MilvusRagVectorStore(
                new AiRagProperties(),
                new RagProperties(),
                new MilvusProperties(),
                () -> {
                    milvusCreations.incrementAndGet();
                    return null;
                });

        assertThat(embeddingCreations).hasValue(0);
        assertThat(milvusCreations).hasValue(0);
    }
}
