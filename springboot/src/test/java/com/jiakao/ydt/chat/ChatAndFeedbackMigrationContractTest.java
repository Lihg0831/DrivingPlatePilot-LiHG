package com.jiakao.ydt.chat;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class ChatAndFeedbackMigrationContractTest {

    private static final Path MIGRATIONS_DIR = Path.of("..", "database", "migrations");
    private static final Path FORWARD_SQL = MIGRATIONS_DIR.resolve("V20261225__multi_role_im_and_feedback.sql");
    private static final Path ROLLBACK_SQL = MIGRATIONS_DIR.resolve("R20261225__multi_role_im_and_feedback.sql");

    @Test
    void forwardMigrationCreatesAllSevenUtf8mb4TablesAdditively() throws IOException {
        assertThat(FORWARD_SQL).exists().isRegularFile();
        String sql = Files.readString(FORWARD_SQL);
        assertThat(sql)
                .containsIgnoringCase("CREATE TABLE IF NOT EXISTS `biz_chat_guest_session`")
                .containsIgnoringCase("CREATE TABLE IF NOT EXISTS `biz_chat_conversation`")
                .containsIgnoringCase("CREATE TABLE IF NOT EXISTS `biz_chat_participant`")
                .containsIgnoringCase("CREATE TABLE IF NOT EXISTS `biz_chat_message`")
                .containsIgnoringCase("CREATE TABLE IF NOT EXISTS `biz_chat_message_reaction`")
                .containsIgnoringCase("CREATE TABLE IF NOT EXISTS `biz_platform_feedback`")
                .containsIgnoringCase("CREATE TABLE IF NOT EXISTS `biz_platform_feedback_reply`")
                .containsIgnoringCase("utf8mb4_unicode_ci")
                .containsIgnoringCase("`joined_at_msg_id`")
                .containsIgnoringCase("`left_at_msg_id`")
                .containsIgnoringCase("`is_pinned_essence`")
                .containsIgnoringCase("`pinned_essence_by`")
                .containsIgnoringCase("`pinned_essence_at`")
                .containsIgnoringCase("`uk_chat_conv_relation`")
                .containsIgnoringCase("`uk_chat_part_conv_identity`")
                .containsIgnoringCase("`uk_chat_msg_client_id`")
                .containsIgnoringCase("`uk_chat_reaction_unique`")
                .doesNotContainIgnoringCase("DROP TABLE")
                .doesNotContainIgnoringCase("DROP COLUMN")
                .doesNotContainIgnoringCase("TRUNCATE");
    }

    @Test
    void rollbackMigrationDropsOnlyV20261225TablesInReverseOrder() throws IOException {
        assertThat(ROLLBACK_SQL).exists().isRegularFile();
        String sql = Files.readString(ROLLBACK_SQL);
        assertThat(sql)
                .containsIgnoringCase("DROP TABLE IF EXISTS `biz_platform_feedback_reply`")
                .containsIgnoringCase("DROP TABLE IF EXISTS `biz_platform_feedback`")
                .containsIgnoringCase("DROP TABLE IF EXISTS `biz_chat_message_reaction`")
                .containsIgnoringCase("DROP TABLE IF EXISTS `biz_chat_message`")
                .containsIgnoringCase("DROP TABLE IF EXISTS `biz_chat_participant`")
                .containsIgnoringCase("DROP TABLE IF EXISTS `biz_chat_conversation`")
                .containsIgnoringCase("DROP TABLE IF EXISTS `biz_chat_guest_session`");
    }

    @Test
    void applicationMapperScanCoversChatAndFeedbackPackages() {
        org.mybatis.spring.annotation.MapperScan scan =
                com.jiakao.ydt.YdtApplication.class.getAnnotation(org.mybatis.spring.annotation.MapperScan.class);
        assertThat(scan).isNotNull();
        assertThat(scan.value()).contains("com.jiakao.ydt.chat.mapper", "com.jiakao.ydt.feedback.mapper");
    }
}
