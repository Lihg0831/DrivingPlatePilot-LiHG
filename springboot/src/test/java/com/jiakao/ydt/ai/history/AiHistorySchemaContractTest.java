package com.jiakao.ydt.ai.history;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class AiHistorySchemaContractTest {

    private static final Path FORWARD_MIGRATION = Path.of(
            "..", "database", "migrations", "V20260729__ai_history_persistence.sql");
    private static final Path ROLLBACK_MIGRATION = Path.of(
            "..", "database", "migrations", "R20260729__ai_history_persistence.sql");
    private static final Path TURN_IDEMPOTENCY_MIGRATION = Path.of(
            "..", "database", "migrations", "V20260908__ai_message_turn_idempotency.sql");
    private static final Path TURN_IDEMPOTENCY_ROLLBACK = Path.of(
            "..", "database", "migrations", "R20260908__ai_message_turn_idempotency.sql");
    private static final Path TRAJECTORY_MIGRATION = Path.of(
            "..", "database", "migrations", "V20260916__agent_graph_trajectory.sql");
    private static final Path TRAJECTORY_ROLLBACK = Path.of(
            "..", "database", "migrations", "R20260916__agent_graph_trajectory.sql");

    @Test
    void trajectoryMigrationAddsGraphMetadataWithoutRemovingTheLegacyToolTrace() throws IOException {
        String migration = Files.readString(TRAJECTORY_MIGRATION);

        assertThat(migration).contains("trajectory_json", "graph_id");
        assertThat(migration).doesNotContain("DROP COLUMN tool_trace_json");
        assertThat(migration)
                .contains("ADD COLUMN `graph_id` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NULL")
                .contains("ADD COLUMN `trajectory_json` mediumtext NULL")
                .contains("CREATE INDEX idx_ai_agent_run_owner_stale ON biz_ai_agent_run"
                        + " (user_id, role_code, status, expires_at)");
        assertThat(migration)
                .as("轨迹列沿用 tool_trace_json 的 mediumtext dialect；本 schema 没有任何 JSON 列类型")
                .doesNotContain("`trajectory_json` json");
    }

    @Test
    void trajectoryRollbackDropsOnlyTheNewIndexAndColumns() throws IOException {
        String rollback = Files.readString(TRAJECTORY_ROLLBACK).replace("\r\n", "\n");
        String statements = rollback.lines()
                .map(String::strip)
                .filter(line -> !line.isEmpty() && !line.startsWith("--"))
                .collect(Collectors.joining("\n"));

        assertThat(statements).isEqualTo("""
                DROP INDEX idx_ai_agent_run_owner_stale ON biz_ai_agent_run;
                ALTER TABLE `biz_ai_agent_run` DROP COLUMN `trajectory_json`;
                ALTER TABLE `biz_ai_agent_run` DROP COLUMN `graph_id`;""");
        assertThat(statements)
                .as("回滚只移除新增字段/索引，绝不删除旧列或整表")
                .doesNotContain("tool_trace_json", "DROP TABLE");
    }

    @Test
    void forwardMigrationCreatesHistoryTablesAndPagingIndexes() throws IOException {
        String migration = Files.readString(FORWARD_MIGRATION);

        assertThat(migration)
                .contains("CREATE TABLE IF NOT EXISTS `biz_ai_conversation`")
                .contains("CREATE TABLE IF NOT EXISTS `biz_ai_message`")
                .contains("CREATE TABLE IF NOT EXISTS `biz_ai_agent_run`")
                .contains("KEY `idx_ai_conversation_owner_recent` (`user_id`, `role_code`, `update_time`, `id`)")
                .contains("KEY `idx_ai_message_owner_page` (`conversation_id`, `user_id`, `role_code`, `id`)")
                .contains("KEY `idx_ai_agent_run_owner_recent` (`user_id`, `role_code`, `agent_type`, `create_time`, `id`)")
                .contains("KEY `idx_ai_agent_run_stale` (`status`, `expires_at`)")
                .contains("`sources_json` mediumtext NULL")
                .contains("`request_json` mediumtext NOT NULL")
                .contains("`result_json` longtext NULL")
                .contains("`tool_trace_json` mediumtext NULL")
                .contains("`last_message_at` datetime(3) NULL")
                .contains("`started_at` datetime(3) NOT NULL")
                .contains("`expires_at` datetime(3) NOT NULL")
                .contains("`completed_at` datetime(3) NULL");
    }

    @Test
    void rollbackDropsOnlyTheThreeHistoryTablesInDependencyOrder() throws IOException {
        assertThat(Files.readString(ROLLBACK_MIGRATION).replace("\r\n", "\n").trim())
                .isEqualTo("""
                        DROP TABLE IF EXISTS `biz_ai_message`;
                        DROP TABLE IF EXISTS `biz_ai_conversation`;
                        DROP TABLE IF EXISTS `biz_ai_agent_run`;""");
    }

    @Test
    void turnIdMigrationAddsAndRemovesTheOwnerRoleUniqueBackstop() throws IOException {
        String migration = Files.readString(TURN_IDEMPOTENCY_MIGRATION)
                .replace("`", "");
        assertThat(migration)
                .contains("GROUP BY conversation_id, user_id, role_code, request_id, message_role")
                .contains("HAVING COUNT(*) > 1")
                .contains("ADD UNIQUE KEY")
                .contains("MySQL rejects the migration if duplicate")
                .contains("uq_ai_message_turn_role")
                .contains("conversation_id", "user_id", "role_code", "request_id", "message_role");
        assertThat(migration)
                .contains("request_id IS NOT NULL")
                .contains("request_id IS NULL historical rows remain compatible");
        assertThat(Files.readString(TURN_IDEMPOTENCY_ROLLBACK).replace("\r\n", "\n").trim())
                .isEqualTo("ALTER TABLE `biz_ai_message`\n    DROP INDEX `uq_ai_message_turn_role`;");
    }

    @Test
    void entitiesResolveToTheirMigrationTables() throws ClassNotFoundException {
        Map<String, String> entityTables = Map.of(
                "com.jiakao.ydt.entity.BizAiConversation", "biz_ai_conversation",
                "com.jiakao.ydt.entity.BizAiMessage", "biz_ai_message",
                "com.jiakao.ydt.entity.BizAiAgentRun", "biz_ai_agent_run");

        MybatisConfiguration configuration = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "ai-history-contract");
        assistant.setCurrentNamespace(AiHistorySchemaContractTest.class.getName());

        for (Map.Entry<String, String> contract : entityTables.entrySet()) {
            Class<?> entityType = Class.forName(contract.getKey());
            TableInfo tableInfo = TableInfoHelper.initTableInfo(assistant, entityType);
            assertThat(tableInfo.getTableName()).isEqualTo(contract.getValue());
            assertThat(tableInfo.getIdType().name()).isEqualTo("AUTO");
            assertThat(tableInfo.getKeyProperty()).isEqualTo("id");
            assertThat(tableInfo.getKeyColumn()).isEqualTo("id");
        }

        assertFields(Class.forName("com.jiakao.ydt.entity.BizAiConversation"), Map.of(
                "id", Long.class,
                "userId", Long.class,
                "roleCode", String.class,
                "title", String.class,
                "messageCount", Integer.class,
                "lastMessageAt", LocalDateTime.class,
                "createTime", LocalDateTime.class,
                "updateTime", LocalDateTime.class));
        assertFields(Class.forName("com.jiakao.ydt.entity.BizAiMessage"), Map.ofEntries(
                Map.entry("id", Long.class),
                Map.entry("conversationId", Long.class),
                Map.entry("userId", Long.class),
                Map.entry("roleCode", String.class),
                Map.entry("messageRole", String.class),
                Map.entry("content", String.class),
                Map.entry("model", String.class),
                Map.entry("sourcesJson", String.class),
                Map.entry("dataSourcesJson", String.class),
                Map.entry("suggestionsJson", String.class),
                Map.entry("requestId", String.class),
                Map.entry("status", String.class),
                Map.entry("createTime", LocalDateTime.class)));
        assertFields(Class.forName("com.jiakao.ydt.entity.BizAiAgentRun"), Map.ofEntries(
                Map.entry("id", Long.class),
                Map.entry("userId", Long.class),
                Map.entry("roleCode", String.class),
                Map.entry("agentType", String.class),
                Map.entry("graphId", String.class),
                Map.entry("modelScopeCode", String.class),
                Map.entry("modelGlobalRevision", Integer.class),
                Map.entry("modelRoleRevision", Integer.class),
                Map.entry("modelName", String.class),
                Map.entry("modelBaseUrl", String.class),
                Map.entry("modelConfigSource", String.class),
                Map.entry("title", String.class),
                Map.entry("requestJson", String.class),
                Map.entry("resultJson", String.class),
                Map.entry("toolTraceJson", String.class),
                Map.entry("trajectoryJson", String.class),
                Map.entry("status", String.class),
                Map.entry("degraded", Boolean.class),
                Map.entry("summary", String.class),
                Map.entry("errorType", String.class),
                Map.entry("errorMessage", String.class),
                Map.entry("startedAt", LocalDateTime.class),
                Map.entry("queuedAt", LocalDateTime.class),
                Map.entry("queueWaitMs", Long.class),
                Map.entry("firstFeedbackMs", Long.class),
                Map.entry("llmCalls", Integer.class),
                Map.entry("toolCalls", Integer.class),
                Map.entry("inputTokens", Long.class),
                Map.entry("outputTokens", Long.class),
                Map.entry("cachedTokens", Long.class),
                Map.entry("usageSource", String.class),
                Map.entry("degradedReasonCode", String.class),
                Map.entry("expiresAt", LocalDateTime.class),
                Map.entry("leaseOwner", String.class),
                Map.entry("leaseHeartbeatAt", LocalDateTime.class),
                Map.entry("leaseExpiresAt", LocalDateTime.class),
                Map.entry("completedAt", LocalDateTime.class),
                Map.entry("durationMs", Long.class),
                Map.entry("createTime", LocalDateTime.class),
                Map.entry("updateTime", LocalDateTime.class)));
    }

    private void assertFields(Class<?> entityType, Map<String, Class<?>> expected) {
        Map<String, Class<?>> actual = Arrays.stream(entityType.getDeclaredFields())
                .filter(field -> !field.isSynthetic())
                .collect(Collectors.toMap(
                        field -> field.getName(),
                        field -> field.getType(),
                        (left, right) -> left,
                        LinkedHashMap::new));
        assertThat(actual).containsExactlyInAnyOrderEntriesOf(expected);
    }
}
