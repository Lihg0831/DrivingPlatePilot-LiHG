package com.jiakao.ydt.database;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class QuestionActionMigrationTest {
    @Test
    void migrationAndDumpDeclareTheSameQuestionActionSchema() throws Exception {
        String migration = Files.readString(Path.of("../database/migrations/V20260901__question_actions.sql"));
        String dump = Files.readString(Path.of("../database/jiakao_yidiantong.sql"));
        assertThat(migration).contains("CREATE TABLE IF NOT EXISTS biz_question_action")
                .contains("UNIQUE KEY uk_user_question (user_id, question_id)")
                .contains("favorite TINYINT NOT NULL DEFAULT 0")
                .contains("marked TINYINT NOT NULL DEFAULT 0");
        assertThat(dump).contains("CREATE TABLE `biz_question_action`")
                .contains("UNIQUE INDEX `uk_user_question`(`user_id` ASC, `question_id` ASC)")
                .contains("`favorite` tinyint NOT NULL DEFAULT 0")
                .contains("`marked` tinyint NOT NULL DEFAULT 0");
    }
}
