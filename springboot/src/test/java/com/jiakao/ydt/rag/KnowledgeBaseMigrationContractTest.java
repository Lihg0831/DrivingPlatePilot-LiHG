package com.jiakao.ydt.rag;

import com.jiakao.ydt.config.RagProperties;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class KnowledgeBaseMigrationContractTest {

    private static final Path MIGRATIONS_DIR = Path.of("..", "database", "migrations");
    private static final Path FORWARD_SQL = MIGRATIONS_DIR.resolve("V20261223__knowledge_base_v2.sql");
    private static final Path ROLLBACK_SQL = MIGRATIONS_DIR.resolve("R20261223__knowledge_base_v2.sql");

    @Test
    void forwardMigrationCreatesNewKnowledgeBaseTablesAndAddsProgressColumnsOnly() throws IOException {
        assertThat(FORWARD_SQL).exists().isRegularFile();
        String sql = Files.readString(FORWARD_SQL);
        assertThat(sql)
                .containsIgnoringCase("CREATE TABLE IF NOT EXISTS `biz_rag_question_index_map`")
                .containsIgnoringCase("CREATE TABLE IF NOT EXISTS `biz_knowledge_document`")
                .containsIgnoringCase("CREATE TABLE IF NOT EXISTS `biz_knowledge_chunk`")
                .containsIgnoringCase("ALTER TABLE `sys_ai_rag_index_state`")
                .containsIgnoringCase("ADD COLUMN `processed_count`")
                .containsIgnoringCase("ADD COLUMN `skipped_count`")
                .containsIgnoringCase("ADD COLUMN `deleted_count`")
                .containsIgnoringCase("ADD COLUMN `pending_sync_count`")
                .doesNotContainIgnoringCase("DROP TABLE")
                .doesNotContainIgnoringCase("DROP COLUMN")
                .doesNotContainIgnoringCase("TRUNCATE");
    }

    @Test
    void rollbackMigrationReversesOnlyV20261223Objects() throws IOException {
        assertThat(ROLLBACK_SQL).exists().isRegularFile();
        String sql = Files.readString(ROLLBACK_SQL);
        assertThat(sql)
                .containsIgnoringCase("DROP TABLE IF EXISTS `biz_knowledge_chunk`")
                .containsIgnoringCase("DROP TABLE IF EXISTS `biz_knowledge_document`")
                .containsIgnoringCase("DROP TABLE IF EXISTS `biz_rag_question_index_map`")
                .containsIgnoringCase("ALTER TABLE `sys_ai_rag_index_state`")
                .containsIgnoringCase("DROP COLUMN `pending_sync_count`")
                .containsIgnoringCase("DROP COLUMN `deleted_count`")
                .containsIgnoringCase("DROP COLUMN `skipped_count`")
                .containsIgnoringCase("DROP COLUMN `processed_count`");
    }

    @Test
    void ragPropertiesBindsDocCollectionAndChunkDefaults() {
        RagProperties props = new RagProperties();
        assertThat(props.getDocCollection()).isEqualTo("ydt_driving_documents");
        assertThat(props.getDocument()).isNotNull();
        assertThat(props.getDocument().getChunk()).isNotNull();
        assertThat(props.getDocument().getChunk().getMaxSize()).isEqualTo(800);
        assertThat(props.getDocument().getChunk().getOverlap()).isEqualTo(100);
    }
}
