package com.jiakao.ydt.migration;

import com.baomidou.mybatisplus.annotation.TableField;
import com.jiakao.ydt.entity.BizAiAgentRun;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 包 6 迁移契约与实体 schema-lag 兼容守卫测试（AC-S6-10、AC-S6-11、AC-S6-12）。
 */
class Pkg6MigrationContractTest {

    private static final Path MIGRATIONS_DIR = Path.of("..", "database", "migrations");
    private static final Path V_SQL = MIGRATIONS_DIR.resolve("V20261235__saas_pkg6_scaling_lease_and_lifecycle.sql");
    private static final Path R_SQL = MIGRATIONS_DIR.resolve("R20261235__saas_pkg6_scaling_lease_and_lifecycle.sql");

    @Test
    void v20261235AndR20261235EnforceAdditiveColumnsIndexesArchiveTablesUtf8mb4AndReverseDrop() throws IOException {
        assertThat(V_SQL).exists().isRegularFile();
        assertThat(R_SQL).exists().isRegularFile();

        String vSql = Files.readString(V_SQL, StandardCharsets.UTF_8);
        String rSql = Files.readString(R_SQL, StandardCharsets.UTF_8);

        List<String> archiveTables = List.of("biz_ai_agent_run_archive", "biz_chat_message_archive");
        for (String table : archiveTables) {
            assertThat(vSql).contains("CREATE TABLE IF NOT EXISTS `" + table + "`");
            assertThat(rSql).contains("DROP TABLE IF EXISTS `" + table + "`");
        }

        Matcher engineMatcher = Pattern.compile("\\) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci").matcher(vSql);
        int engineCount = 0;
        while (engineMatcher.find()) {
            engineCount++;
        }
        assertThat(engineCount).isEqualTo(2);

        String vSqlNoComments = vSql.replaceAll("(?m)^--.*$", "");
        assertThat(vSqlNoComments)
                .doesNotContainIgnoringCase("FOREIGN KEY")
                .doesNotContainIgnoringCase("INSERT INTO")
                .doesNotContainIgnoringCase("biz_review")
                .contains("lease_owner")
                .contains("lease_heartbeat_at")
                .contains("lease_expires_at")
                .contains("idx_ai_agent_run_lease")
                .contains("idx_ai_agent_run_lifecycle")
                .contains("idx_alert_status_time")
                .contains("idx_chat_msg_create_time")
                .contains("idx_refresh_revoked_time");

        int dropChatArchivePos = rSql.indexOf("DROP TABLE IF EXISTS `biz_chat_message_archive`");
        int dropAgentArchivePos = rSql.indexOf("DROP TABLE IF EXISTS `biz_ai_agent_run_archive`");
        int dropRefreshIdxPos = rSql.indexOf("DROP INDEX `idx_refresh_revoked_time`");
        int dropChatIdxPos = rSql.indexOf("DROP INDEX `idx_chat_msg_create_time`");
        int dropAlertIdxPos = rSql.indexOf("DROP INDEX `idx_alert_status_time`");
        int dropLeaseColPos = rSql.indexOf("DROP COLUMN `lease_owner`");
        assertThat(dropChatArchivePos).isGreaterThan(-1);
        assertThat(dropAgentArchivePos).isGreaterThan(dropChatArchivePos);
        assertThat(dropRefreshIdxPos).isGreaterThan(dropAgentArchivePos);
        assertThat(dropChatIdxPos).isGreaterThan(dropRefreshIdxPos);
        assertThat(dropAlertIdxPos).isGreaterThan(dropChatIdxPos);
        assertThat(dropLeaseColPos).isGreaterThan(dropAlertIdxPos);
    }

    @Test
    void bizAiAgentRunMarksLeaseColumnsSelectFalseForSchemaLagCompatibility() throws NoSuchFieldException {
        for (String fieldName : List.of("leaseOwner", "leaseHeartbeatAt", "leaseExpiresAt")) {
            Field f = BizAiAgentRun.class.getDeclaredField(fieldName);
            TableField tf = f.getAnnotation(TableField.class);
            assertThat(tf)
                    .as("BizAiAgentRun.%s must have @TableField(select = false)", fieldName)
                    .isNotNull();
            assertThat(tf.select()).isFalse();
        }
    }
}
