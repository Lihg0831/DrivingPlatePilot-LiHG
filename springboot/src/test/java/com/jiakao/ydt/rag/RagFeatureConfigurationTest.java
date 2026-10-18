package com.jiakao.ydt.rag;

import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RagFeatureConfigurationTest {

    @Test
    void defaultsKeepRagDisabledAndBoundSearchCost() {
        AiRagProperties ai = new AiRagProperties();
        RagProperties rag = new RagProperties();

        assertThat(ai.isEnabled()).isFalse();
        assertThat(ai.getVectorDimension()).isEqualTo(1024);
        assertThat(ai.getEmbeddingBatchSize()).isEqualTo(10);
        assertThat(ai.getMaxTopK()).isEqualTo(20);
        assertThat(rag.getCollection()).isEqualTo("ydt_driving_knowledge");
        assertThat(rag.getTopK()).isEqualTo(5);
        assertThat(rag.getMinScore()).isEqualTo(0.25f);
    }
}
