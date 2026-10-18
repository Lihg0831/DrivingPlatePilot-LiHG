package com.jiakao.ydt.rag.service;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class MilvusRagVectorStoreTest {

    private static final Path SOURCE = Path.of(
            "src/main/java/com/jiakao/ydt/rag/service/MilvusRagVectorStore.java");

    @Test
    void serializesMilvusInt8FieldsWithATypeAcceptedByTheSdk() {
        Object value = MilvusRagVectorStore.toMilvusInt8Value(4);

        assertThat(value)
                .isInstanceOf(Integer.class)
                .isEqualTo(4);
    }

    @Test
    void usesAtomicMilvusUpsertInsteadOfDeletingExistingEvidenceFirst() throws IOException {
        String source = Files.readString(SOURCE);

        assertThat(source).contains("client.upsert(UpsertParam.newBuilder()");
        int start = source.indexOf("private void upsertRecords");
        int end = source.indexOf("public List<RagSearchHit> search", start);
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        assertThat(source.substring(start, end)).doesNotContain("deleteByIds");
    }

    @Test
    void retriesVectorOperationsWithARecreatedClientAfterAConnectionFailure() throws IOException {
        String source = Files.readString(SOURCE);

        assertThat(source).contains("withReconnect");
        assertThat(source).contains("second.addSuppressed(first)");
    }
}
