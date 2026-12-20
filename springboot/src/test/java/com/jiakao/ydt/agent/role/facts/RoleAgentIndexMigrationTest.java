package com.jiakao.ydt.agent.role.facts;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class RoleAgentIndexMigrationTest {

    private static final Pattern CREATE_INDEX = Pattern.compile(
            "(?i)CREATE\\s+INDEX\\s+(\\w+)\\s+ON\\s+(\\w+)\\s*\\([^;]+\\)\\s*;");
    private static final Pattern DROP_INDEX = Pattern.compile(
            "(?i)DROP\\s+INDEX\\s+(\\w+)\\s+ON\\s+(\\w+)\\s*;");
    private static final List<IndexTable> EXPECTED_INDEXES = List.of(
            new IndexTable("idx_ra_student_school_coach", "sys_student"),
            new IndexTable("idx_ra_appointment_school_coach_time", "biz_appointment"),
            new IndexTable("idx_ra_appointment_school_time_status", "biz_appointment"),
            new IndexTable("idx_ra_training_school_coach_date", "biz_training"),
            new IndexTable("idx_ra_training_school_student_date", "biz_training"),
            new IndexTable("idx_ra_exam_reg_school_student_date", "biz_exam_registration"),
            new IndexTable("idx_ra_exam_reg_school_date_status", "biz_exam_registration"),
            new IndexTable("idx_ra_enrollment_school_created_status", "biz_enrollment"),
            new IndexTable("idx_ra_mock_exam_user_created", "biz_mock_exam"),
            new IndexTable("idx_ra_ai_run_started_status", "biz_ai_agent_run"));

    @Test
    void forwardAndRollbackMigrationsContainEveryRoleAgentReadIndexExactlyOnce() throws IOException {
        String forward = readMigration("V20260817__role_agent_read_indexes.sql");
        String rollback = readMigration("R20260817__role_agent_read_indexes.sql");

        List<IndexTable> created = parseStatements(forward, CREATE_INDEX);
        List<IndexTable> dropped = parseStatements(rollback, DROP_INDEX);

        assertThat(created).containsExactlyElementsOf(EXPECTED_INDEXES);
        assertThat(dropped).containsExactlyElementsOf(reversed(EXPECTED_INDEXES));
        assertThat(forward).doesNotContain("contact_phone", "contact_email", "id_card");
    }

    @Test
    void newMysqlVolumeRequiresHistoryThenRagMigrationsAndTheirTables() throws IOException {
        String history = readMigration("V20260729__ai_history_persistence.sql");
        String rag = readMigration("V20260729.1__ai_rag_index_state.sql");
        String readme = Files.readString(Path.of("..", "README.md"));

        assertThat(history)
                .contains("CREATE TABLE IF NOT EXISTS `biz_ai_conversation`",
                        "CREATE TABLE IF NOT EXISTS `biz_ai_message`",
                        "CREATE TABLE IF NOT EXISTS `biz_ai_agent_run`");
        assertThat(rag)
                .contains("CREATE TABLE IF NOT EXISTS `sys_ai_rag_index_state`");

        int baselinePosition = readme.indexOf("V20260101__baseline_schema.sql");
        int historyPosition = readme.indexOf("V20260729__ai_history_persistence.sql");
        int ragPosition = readme.indexOf("V20260729.1__ai_rag_index_state.sql");
        assertThat(readme)
                .contains("FLYWAY_ENABLED=true",
                        "缺任一表时，部署尚未完成",
                        "不得把缺表当成空数据");
        assertThat(baselinePosition).isGreaterThanOrEqualTo(0);
        assertThat(historyPosition).isGreaterThan(baselinePosition);
        assertThat(ragPosition).isGreaterThan(historyPosition);
    }

    private String readMigration(String fileName) throws IOException {
        return Files.readString(Path.of("..", "database", "migrations", fileName));
    }

    private List<IndexTable> parseStatements(String sql, Pattern pattern) {
        Matcher matcher = pattern.matcher(sql);
        return matcher.results()
                .map(result -> new IndexTable(result.group(1), result.group(2)))
                .toList();
    }

    private List<IndexTable> reversed(List<IndexTable> indexes) {
        List<IndexTable> reversed = new ArrayList<>(indexes);
        Collections.reverse(reversed);
        return reversed;
    }

    private record IndexTable(String index, String table) {
    }
}
