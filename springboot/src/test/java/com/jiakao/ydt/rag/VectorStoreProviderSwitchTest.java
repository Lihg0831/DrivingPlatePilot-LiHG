package com.jiakao.ydt.rag;

import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.MilvusProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.rag.config.QdrantProperties;
import com.jiakao.ydt.rag.config.RagVectorStoreProperties;
import com.jiakao.ydt.rag.dto.RagSearchRequest;
import com.jiakao.ydt.rag.dto.RagStatusResponse;
import com.jiakao.ydt.rag.service.DocumentVectorStore;
import com.jiakao.ydt.rag.service.MilvusDocumentVectorStore;
import com.jiakao.ydt.rag.service.MilvusRagVectorStore;
import com.jiakao.ydt.rag.service.QdrantDocumentVectorStore;
import com.jiakao.ydt.rag.service.QdrantRagVectorStore;
import com.jiakao.ydt.rag.service.RagVectorStore;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class VectorStoreProviderSwitchTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(
                    TestConfig.class,
                    QdrantRagVectorStore.class,
                    QdrantDocumentVectorStore.class,
                    MilvusRagVectorStore.class,
                    MilvusDocumentVectorStore.class);

    @Test
    void defaultsToQdrantWhenProviderPropertyIsUnset() {
        contextRunner.run(ctx -> {
            assertThat(ctx).hasSingleBean(RagVectorStore.class);
            assertThat(ctx).hasSingleBean(DocumentVectorStore.class);
            assertThat(ctx.getBean(RagVectorStore.class)).isInstanceOf(QdrantRagVectorStore.class);
            assertThat(ctx.getBean(DocumentVectorStore.class)).isInstanceOf(QdrantDocumentVectorStore.class);
            assertThat(ctx.getBean(RagVectorStore.class).providerName()).isEqualTo("qdrant");
            assertThat(ctx).doesNotHaveBean(MilvusRagVectorStore.class);
            assertThat(ctx).doesNotHaveBean(MilvusDocumentVectorStore.class);
        });
    }

    @Test
    void selectsQdrantExplicitlyWhenProviderIsQdrant() {
        contextRunner.withPropertyValues("rag.vector-store.provider=qdrant")
                .run(ctx -> {
                    assertThat(ctx.getBean(RagVectorStore.class)).isInstanceOf(QdrantRagVectorStore.class);
                    assertThat(ctx.getBean(DocumentVectorStore.class)).isInstanceOf(QdrantDocumentVectorStore.class);
                    assertThat(ctx).doesNotHaveBean(MilvusRagVectorStore.class);
                });
    }

    @Test
    void switchesToMilvusWhenProviderIsMilvus() {
        contextRunner.withPropertyValues("rag.vector-store.provider=milvus")
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(RagVectorStore.class);
                    assertThat(ctx).hasSingleBean(DocumentVectorStore.class);
                    assertThat(ctx.getBean(RagVectorStore.class)).isInstanceOf(MilvusRagVectorStore.class);
                    assertThat(ctx.getBean(DocumentVectorStore.class)).isInstanceOf(MilvusDocumentVectorStore.class);
                    assertThat(ctx.getBean(RagVectorStore.class).providerName()).isEqualTo("milvus");
                    assertThat(ctx).doesNotHaveBean(QdrantRagVectorStore.class);
                    assertThat(ctx).doesNotHaveBean(QdrantDocumentVectorStore.class);
                });
    }

    @Test
    void preservesBackwardCompatibleConstructorsOnRagDtos() {
        RagStatusResponse legacy13 = new RagStatusResponse(
                true, "c1", "SUCCEEDED", false, 1, false,
                10, 10, 0, 100L, null, null, null);
        assertThat(legacy13.vectorStoreProvider()).isEqualTo("milvus");

        RagSearchRequest req3 = new RagSearchRequest("酒驾", 1, 5);
        assertThat(req3.licenseType()).isNull();
        assertThat(req3.regionCode()).isNull();

        RagSearchRequest req5 = new RagSearchRequest("酒驾", 1, 5, "ALL", "TRAFFIC_LAW");
        assertThat(req5.licenseType()).isNull();
        assertThat(req5.regionCode()).isNull();
    }

    @Configuration
    @EnableConfigurationProperties({
            AiRagProperties.class,
            RagProperties.class,
            MilvusProperties.class,
            QdrantProperties.class,
            RagVectorStoreProperties.class
    })
    static class TestConfig {
    }
}
