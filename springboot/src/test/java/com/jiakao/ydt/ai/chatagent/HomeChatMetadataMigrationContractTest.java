package com.jiakao.ydt.ai.chatagent;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class HomeChatMetadataMigrationContractTest {

    private static final Path MIGRATIONS_DIR = Path.of("..", "database", "migrations");
    private static final Path FORWARD_SQL = MIGRATIONS_DIR.resolve("V20261221__home_chat_agent_metadata.sql");
    private static final Path ROLLBACK_SQL = MIGRATIONS_DIR.resolve("R20261221__home_chat_agent_metadata.sql");

    @Test
    void forwardMigrationIsStrictlyAdditiveOnBizAiMessage() throws IOException {
        assertThat(FORWARD_SQL).exists().isRegularFile();
        String sql = Files.readString(FORWARD_SQL);
        assertThat(sql)
                .containsIgnoringCase("ALTER TABLE `biz_ai_message`")
                .containsIgnoringCase("ADD COLUMN `data_sources_json` text NULL")
                .containsIgnoringCase("ADD COLUMN `suggestions_json` text NULL")
                .doesNotContainIgnoringCase("DROP COLUMN")
                .doesNotContainIgnoringCase("DROP TABLE")
                .doesNotContainIgnoringCase("TRUNCATE")
                .doesNotContainIgnoringCase("DELETE FROM");
    }

    @Test
    void rollbackMigrationDropsOnlyAddedMetadataColumns() throws IOException {
        assertThat(ROLLBACK_SQL).exists().isRegularFile();
        String sql = Files.readString(ROLLBACK_SQL);
        assertThat(sql)
                .containsIgnoringCase("ALTER TABLE `biz_ai_message`")
                .containsIgnoringCase("DROP COLUMN `suggestions_json`")
                .containsIgnoringCase("DROP COLUMN `data_sources_json`")
                .doesNotContainIgnoringCase("DROP TABLE");
    }
}
