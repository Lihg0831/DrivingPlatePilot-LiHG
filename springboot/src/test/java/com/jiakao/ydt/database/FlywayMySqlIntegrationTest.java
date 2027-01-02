package com.jiakao.ydt.database;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * SPEC-02B T2B-1 / T2B-2 real MySQL 8 Flyway verification:
 * 1) Empty database full chain (V20260101 baseline -> V20261233 latest), including DELIMITER stored procedures;
 * 2) Schema drift check against existing local database (jiakao_yidiantong);
 * 3) Existing database baseline at latest version without re-running baseline/history;
 * 4) Checksum / bad SQL failure path fails fast with FlywayException.
 */
@EnabledIfEnvironmentVariable(named = "RUN_MYSQL_FLYWAY_TESTS", matches = "true")
class FlywayMySqlIntegrationTest {

    private static final String HOST = System.getenv().getOrDefault("TEST_MYSQL_HOST", "127.0.0.1");
    private static final String PORT = System.getenv().getOrDefault("TEST_MYSQL_PORT", "3306");
    private static final String USER = System.getenv().getOrDefault("SPRING_DATASOURCE_USERNAME", "root");
    private static final String PASSWORD = System.getenv().getOrDefault("SPRING_DATASOURCE_PASSWORD", "");
    private static final String EXISTING_DB = System.getenv().getOrDefault("TEST_MYSQL_EXISTING_DB", "jiakao_yidiantong");

    private String jdbcUrl(String db) {
        return "jdbc:mysql://" + HOST + ":" + PORT + "/" + db
                + "?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true";
    }

    @Test
    void emptyDatabaseMigratesCleanlyAndMatchesExistingSchemaWithZeroDrift() throws Exception {
        String tempDb = "jiakao_flyway_empty_verify";
        try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            st.execute("CREATE DATABASE `" + tempDb + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }

        try {
            Flyway flyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .baselineOnMigrate(false)
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();

            MigrateResult result = flyway.migrate();
            assertThat(result.success).isTrue();
            assertThat(result.migrationsExecuted).isGreaterThanOrEqualTo(26);
            assertThat(result.targetSchemaVersion).isEqualTo("20261235");

            // Confirm baseline did not import data rows (except singleton sys_ai_rag_index_state)
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM biz_question")) {
                rs.next();
                assertThat(rs.getInt(1)).isZero();
            }

            // Schema drift diff against existing local database
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> fresh = readSchema(admin, tempDb);
                Map<String, TableSnapshot> existing = readSchema(admin, EXISTING_DB);
                // Ignore flyway_schema_history in diff
                fresh.remove("flyway_schema_history");
                existing.remove("flyway_schema_history");

                StringBuilder report = new StringBuilder();
                Set<String> allTables = new TreeSet<>();
                allTables.addAll(fresh.keySet());
                allTables.addAll(existing.keySet());

                for (String table : allTables) {
                    if (!fresh.containsKey(table)) {
                        report.append("MISSING IN FRESH: ").append(table).append('\n');
                        continue;
                    }
                    if (!existing.containsKey(table)) {
                        report.append("EXTRA IN FRESH: ").append(table).append('\n');
                        continue;
                    }
                    TableSnapshot f = fresh.get(table);
                    TableSnapshot e = existing.get(table);
                    if (!f.columns.equals(e.columns)) {
                        report.append("COLUMN DIFF on ").append(table)
                                .append("\n  fresh   : ").append(f.columns)
                                .append("\n  existing: ").append(e.columns).append('\n');
                    }
                    if (!f.indexes.equals(e.indexes)) {
                        report.append("INDEX DIFF on ").append(table)
                                .append("\n  fresh   : ").append(f.indexes)
                                .append("\n  existing: ").append(e.indexes).append('\n');
                    }
                }
                assertThat(report.toString())
                        .as("Schema drift between fresh Flyway migration and existing %s", EXISTING_DB)
                        .isEmpty();
            }
        } finally {
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
                 Statement st = admin.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            }
        }
    }

    @Test
    void existingDatabaseBaselineSkipsHistoryAndAppliesOnlyNewerMigrations(@TempDir Path tempDir) throws Exception {
        String tempDb = "jiakao_flyway_existing_verify";
        try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            st.execute("CREATE DATABASE `" + tempDb + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }

        try {
            // Simulate existing DB already at 20261235 without flyway_schema_history
            Flyway seed = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .load();
            seed.migrate();
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 Statement st = conn.createStatement()) {
                st.execute("DROP TABLE flyway_schema_history");
            }

            // Copy all V migrations + add a simulated newer V20261236 migration
            Path migrationsDir = Path.of("..", "database", "migrations");
            try (var stream = Files.list(migrationsDir)) {
                for (Path p : stream.toList()) {
                    String name = p.getFileName().toString();
                    if (name.startsWith("V") && name.endsWith(".sql")) {
                        Files.copy(p, tempDir.resolve(name));
                    }
                }
            }
            Files.writeString(tempDir.resolve("V20261236__simulated_followup.sql"),
                    "CREATE TABLE `tmp_flyway_followup_check` (`id` bigint NOT NULL PRIMARY KEY) ENGINE=InnoDB;\n");

            Flyway existingFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("filesystem:" + tempDir.toAbsolutePath())
                    .baselineVersion("20261235")
                    .baselineOnMigrate(false)
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();

            existingFlyway.baseline();
            MigrateResult result = existingFlyway.migrate();
            assertThat(result.success).isTrue();
            assertThat(result.migrationsExecuted).isEqualTo(1);
            assertThat(result.targetSchemaVersion).isEqualTo("20261236");

            MigrationInfo[] applied = existingFlyway.info().applied();
            assertThat(applied).hasSize(2); // Baseline 20261235 + V20261236
        } finally {
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
                 Statement st = admin.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            }
        }
    }

    @Test
    void v20261225ForwardRollbackAndReapplyDrillOnIsolatedDatabase() throws Exception {
        String tempDb = "jiakao_flyway_v20261225_drill";
        try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            st.execute("CREATE DATABASE `" + tempDb + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }

        try {
            // 1) Migrate to 20261223 and snapshot
            Flyway beforeFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261223")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            assertThat(beforeFlyway.migrate().success).isTrue();

            Map<String, TableSnapshot> beforeSnap;
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                beforeSnap = readSchema(admin, tempDb);
                beforeSnap.remove("flyway_schema_history");
            }

            // 2) Forward migrate to 20261225 and verify all 7 tables + utf8mb4_unicode_ci
            Flyway latestFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261225")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            MigrateResult forward = latestFlyway.migrate();
            assertThat(forward.success).isTrue();
            assertThat(forward.targetSchemaVersion).isEqualTo("20261225");

            Set<String> expectedTables = Set.of(
                    "biz_chat_guest_session",
                    "biz_chat_conversation",
                    "biz_chat_participant",
                    "biz_chat_message",
                    "biz_chat_message_reaction",
                    "biz_platform_feedback",
                    "biz_platform_feedback_reply"
            );
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT TABLE_NAME, TABLE_COLLATION FROM information_schema.TABLES WHERE TABLE_SCHEMA = ?")) {
                ps.setString(1, tempDb);
                Map<String, String> collations = new LinkedHashMap<>();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        collations.put(rs.getString(1), rs.getString(2));
                    }
                }
                for (String t : expectedTables) {
                    assertThat(collations).containsKey(t);
                    assertThat(collations.get(t)).isEqualTo("utf8mb4_unicode_ci");
                }
            }

            // 3) Apply R20261225 rollback script + remove 20261225 history row and assert zero drift vs 20261223
            String rollbackSql = Files.readString(Path.of("..", "database", "migrations", "R20261225__multi_role_im_and_feedback.sql"));
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 Statement st = conn.createStatement()) {
                for (String stmt : rollbackSql.split(";")) {
                    String trimmed = stmt.replaceAll("(?m)^--.*$", "").trim();
                    if (!trimmed.isEmpty()) {
                        st.execute(trimmed);
                    }
                }
                st.execute("DELETE FROM flyway_schema_history WHERE version = '20261225'");
            }

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterRollback = readSchema(admin, tempDb);
                afterRollback.remove("flyway_schema_history");
                assertThat(afterRollback.keySet()).containsExactlyElementsOf(beforeSnap.keySet());
                for (String table : beforeSnap.keySet()) {
                    assertThat(afterRollback.get(table).columns).isEqualTo(beforeSnap.get(table).columns);
                    assertThat(afterRollback.get(table).indexes).isEqualTo(beforeSnap.get(table).indexes);
                }
            }

            // 4) Re-apply 20261225 cleanly
            MigrateResult reapply = latestFlyway.migrate();
            assertThat(reapply.success).isTrue();
            assertThat(reapply.migrationsExecuted).isEqualTo(1);
            assertThat(reapply.targetSchemaVersion).isEqualTo("20261225");
        } finally {
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
                 Statement st = admin.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            }
        }
    }

    @Test
    void v20261227ForwardRollbackAndReapplyDrillOnIsolatedDatabase() throws Exception {
        String tempDb = "jiakao_flyway_v20261227_drill";
        try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            st.execute("CREATE DATABASE `" + tempDb + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }

        try {
            // 1) Migrate to 20261225 and snapshot
            Flyway beforeFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261225")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            assertThat(beforeFlyway.migrate().success).isTrue();

            Map<String, TableSnapshot> beforeSnap;
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                beforeSnap = readSchema(admin, tempDb);
                beforeSnap.remove("flyway_schema_history");
            }

            // 2) Forward migrate to 20261227 and verify biz_ai_review_insight + utf8mb4_unicode_ci
            Flyway latestFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261227")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            MigrateResult forward = latestFlyway.migrate();
            assertThat(forward.success).isTrue();
            assertThat(forward.targetSchemaVersion).isEqualTo("20261227");

            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT TABLE_NAME, TABLE_COLLATION FROM information_schema.TABLES WHERE TABLE_SCHEMA = ? AND TABLE_NAME = 'biz_ai_review_insight'")) {
                ps.setString(1, tempDb);
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString(1)).isEqualTo("biz_ai_review_insight");
                    assertThat(rs.getString(2)).isEqualTo("utf8mb4_unicode_ci");
                }
            }

            // 3) Apply R20261227 rollback script + remove 20261227 history row and assert zero drift vs 20261225
            String rollbackSql = Files.readString(Path.of("..", "database", "migrations", "R20261227__ai_review_insight_cache.sql"));
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 Statement st = conn.createStatement()) {
                for (String stmt : rollbackSql.split(";")) {
                    String trimmed = stmt.replaceAll("(?m)^--.*$", "").trim();
                    if (!trimmed.isEmpty()) {
                        st.execute(trimmed);
                    }
                }
                st.execute("DELETE FROM flyway_schema_history WHERE version = '20261227'");
            }

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterRollback = readSchema(admin, tempDb);
                afterRollback.remove("flyway_schema_history");
                assertThat(afterRollback.keySet()).containsExactlyElementsOf(beforeSnap.keySet());
                for (String table : beforeSnap.keySet()) {
                    assertThat(afterRollback.get(table).columns).isEqualTo(beforeSnap.get(table).columns);
                    assertThat(afterRollback.get(table).indexes).isEqualTo(beforeSnap.get(table).indexes);
                }
            }

            // 4) Re-apply 20261227 cleanly
            MigrateResult reapply = latestFlyway.migrate();
            assertThat(reapply.success).isTrue();
            assertThat(reapply.migrationsExecuted).isEqualTo(1);
            assertThat(reapply.targetSchemaVersion).isEqualTo("20261227");
        } finally {
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
                 Statement st = admin.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            }
        }
    }

    @Test
    void v20261228ForwardRollbackAndReapplyDrillOnIsolatedDatabase() throws Exception {
        String tempDb = "jiakao_flyway_v20261228_drill";
        try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            st.execute("CREATE DATABASE `" + tempDb + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }

        try {
            // 1) Migrate to 20261227 and snapshot
            Flyway beforeFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261227")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            assertThat(beforeFlyway.migrate().success).isTrue();

            Map<String, TableSnapshot> beforeSnap;
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                beforeSnap = readSchema(admin, tempDb);
                beforeSnap.remove("flyway_schema_history");
            }

            // 2) Forward migrate to 20261228 and verify 6 nullable AI triage columns + idx_fb_ai_cluster
            Flyway latestFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261228")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            MigrateResult forward = latestFlyway.migrate();
            assertThat(forward.success).isTrue();
            assertThat(forward.targetSchemaVersion).isEqualTo("20261228");

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterForward = readSchema(admin, tempDb);
                TableSnapshot fb = afterForward.get("biz_platform_feedback");
                assertThat(fb).isNotNull();
                assertThat(fb.columns).containsKeys(
                        "ai_sentiment",
                        "ai_urgency",
                        "ai_cluster_key",
                        "ai_summary",
                        "ai_triage_source",
                        "ai_triaged_at");
                assertThat(fb.indexes).anyMatch(idx -> idx.startsWith("idx_fb_ai_cluster|"));
            }

            // 3) Apply R20261228 rollback script + remove 20261228 history row and assert zero drift vs 20261227
            String rollbackSql = Files.readString(Path.of("..", "database", "migrations", "R20261228__feedback_ai_triage_metadata.sql"));
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 Statement st = conn.createStatement()) {
                for (String stmt : rollbackSql.split(";")) {
                    String trimmed = stmt.replaceAll("(?m)^--.*$", "").trim();
                    if (!trimmed.isEmpty()) {
                        st.execute(trimmed);
                    }
                }
                st.execute("DELETE FROM flyway_schema_history WHERE version = '20261228'");
            }

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterRollback = readSchema(admin, tempDb);
                afterRollback.remove("flyway_schema_history");
                assertThat(afterRollback.keySet()).containsExactlyElementsOf(beforeSnap.keySet());
                for (String table : beforeSnap.keySet()) {
                    assertThat(afterRollback.get(table).columns).isEqualTo(beforeSnap.get(table).columns);
                    assertThat(afterRollback.get(table).indexes).isEqualTo(beforeSnap.get(table).indexes);
                }
            }

            // 4) Re-apply 20261228 cleanly
            MigrateResult reapply = latestFlyway.migrate();
            assertThat(reapply.success).isTrue();
            assertThat(reapply.migrationsExecuted).isEqualTo(1);
            assertThat(reapply.targetSchemaVersion).isEqualTo("20261228");
        } finally {
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
                 Statement st = admin.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            }
        }
    }

    @Test
    void v20261229ForwardRollbackAndReapplyDrillOnIsolatedDatabase() throws Exception {
        String tempDb = "jiakao_flyway_v20261229_drill";
        try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            st.execute("CREATE DATABASE `" + tempDb + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }

        try {
            Flyway beforeFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261228")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            assertThat(beforeFlyway.migrate().success).isTrue();

            Map<String, TableSnapshot> beforeSnap;
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                beforeSnap = readSchema(admin, tempDb);
                beforeSnap.remove("flyway_schema_history");
            }

            Flyway latestFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261229")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            MigrateResult forward = latestFlyway.migrate();
            assertThat(forward.success).isTrue();
            assertThat(forward.targetSchemaVersion).isEqualTo("20261229");

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterForward = readSchema(admin, tempDb);
                TableSnapshot reg = afterForward.get("biz_exam_registration");
                assertThat(reg).isNotNull();
                assertThat(reg.columns).containsKeys(
                        "official_booking_status",
                        "official_receipt_no",
                        "official_booked_at");
            }

            String rollbackSql = Files.readString(Path.of("..", "database", "migrations", "R20261229__exam_official_booking_sync.sql"));
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 Statement st = conn.createStatement()) {
                for (String stmt : rollbackSql.split(";")) {
                    String trimmed = stmt.replaceAll("(?m)^--.*$", "").trim();
                    if (!trimmed.isEmpty()) {
                        st.execute(trimmed);
                    }
                }
                st.execute("DELETE FROM flyway_schema_history WHERE version = '20261229'");
            }

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterRollback = readSchema(admin, tempDb);
                afterRollback.remove("flyway_schema_history");
                assertThat(afterRollback.keySet()).containsExactlyElementsOf(beforeSnap.keySet());
                for (String table : beforeSnap.keySet()) {
                    assertThat(afterRollback.get(table).columns).isEqualTo(beforeSnap.get(table).columns);
                    assertThat(afterRollback.get(table).indexes).isEqualTo(beforeSnap.get(table).indexes);
                }
            }

            MigrateResult reapply = latestFlyway.migrate();
            assertThat(reapply.success).isTrue();
            assertThat(reapply.migrationsExecuted).isEqualTo(1);
            assertThat(reapply.targetSchemaVersion).isEqualTo("20261229");
        } finally {
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
                 Statement st = admin.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            }
        }
    }

    @Test
    void v20261230ForwardRollbackAndReapplyDrillOnIsolatedDatabase() throws Exception {
        String tempDb = "jiakao_flyway_v20261230_drill";
        try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            st.execute("CREATE DATABASE `" + tempDb + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }

        try {
            // 1) Migrate to 20261229 and snapshot
            Flyway beforeFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261229")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            assertThat(beforeFlyway.migrate().success).isTrue();

            Map<String, TableSnapshot> beforeSnap;
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                beforeSnap = readSchema(admin, tempDb);
                beforeSnap.remove("flyway_schema_history");
            }

            // 2) Forward migrate to 20261230 and verify 4 new tables (utf8mb4_unicode_ci) + additive columns/indexes
            Flyway latestFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261230")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            MigrateResult forward = latestFlyway.migrate();
            assertThat(forward.success).isTrue();
            assertThat(forward.migrationsExecuted).isEqualTo(1);
            assertThat(forward.targetSchemaVersion).isEqualTo("20261230");

            Set<String> expectedNewTables = Set.of(
                    "sys_school_invite_code",
                    "sys_refresh_token",
                    "sys_audit_log",
                    "biz_content_report"
            );
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT TABLE_NAME, TABLE_COLLATION FROM information_schema.TABLES WHERE TABLE_SCHEMA = ?")) {
                ps.setString(1, tempDb);
                Map<String, String> collations = new LinkedHashMap<>();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        collations.put(rs.getString(1), rs.getString(2));
                    }
                }
                for (String t : expectedNewTables) {
                    assertThat(collations).containsKey(t);
                    assertThat(collations.get(t)).isEqualTo("utf8mb4_unicode_ci");
                }
            }

            Map<String, TableSnapshot> afterForward;
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                afterForward = readSchema(admin, tempDb);
                afterForward.remove("flyway_schema_history");

                TableSnapshot school = afterForward.get("sys_school");
                assertThat(school).isNotNull();
                assertThat(school.columns).containsKeys("audit_status", "audit_remark", "audited_by", "audited_at");

                TableSnapshot coach = afterForward.get("sys_coach");
                assertThat(coach).isNotNull();
                assertThat(coach.columns).containsKeys(
                        "audit_status", "audit_remark", "audited_by", "audited_at", "invited_by_code");

                TableSnapshot student = afterForward.get("sys_student");
                assertThat(student).isNotNull();
                assertThat(student.columns).containsKeys("id_card_cipher", "id_card_hash", "id_card_masked");
                assertThat(student.indexes).anyMatch(idx -> idx.startsWith("idx_student_id_card_hash|"));

                TableSnapshot enrollment = afterForward.get("biz_enrollment");
                assertThat(enrollment).isNotNull();
                assertThat(enrollment.columns).containsKeys("id_card_cipher", "id_card_hash", "id_card_masked");
                assertThat(enrollment.indexes).anyMatch(idx -> idx.startsWith("idx_enrollment_id_card_hash|"));

                TableSnapshot review = afterForward.get("biz_review");
                assertThat(review).isNotNull();
                assertThat(review.columns).containsKey("hidden");

                assertThat(afterForward.get("sys_school_invite_code").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_invite_code|"))
                        .anyMatch(idx -> idx.startsWith("idx_school_status|"));
                assertThat(afterForward.get("sys_refresh_token").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_refresh_token_hash|"))
                        .anyMatch(idx -> idx.startsWith("idx_refresh_user_family|"))
                        .anyMatch(idx -> idx.startsWith("idx_refresh_expires|"));
                assertThat(afterForward.get("sys_audit_log").indexes)
                        .anyMatch(idx -> idx.startsWith("idx_audit_time|"))
                        .anyMatch(idx -> idx.startsWith("idx_audit_module_action|"))
                        .anyMatch(idx -> idx.startsWith("idx_audit_operator|"))
                        .anyMatch(idx -> idx.startsWith("idx_audit_school|"));
                assertThat(afterForward.get("biz_content_report").indexes)
                        .anyMatch(idx -> idx.startsWith("idx_report_status_time|"))
                        .anyMatch(idx -> idx.startsWith("idx_report_target|"))
                        .anyMatch(idx -> idx.startsWith("idx_report_school|"))
                        .anyMatch(idx -> idx.startsWith("idx_report_reporter|"));
            }

            // 3) Apply R20261230 rollback script + remove 20261230 history row and assert zero drift vs 20261229
            String rollbackSql = Files.readString(
                    Path.of("..", "database", "migrations", "R20261230__saas_pkg1_security_audit_and_onboarding.sql"));
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 Statement st = conn.createStatement()) {
                for (String stmt : rollbackSql.split(";")) {
                    String trimmed = stmt.replaceAll("(?m)^--.*$", "").trim();
                    if (!trimmed.isEmpty()) {
                        st.execute(trimmed);
                    }
                }
                st.execute("DELETE FROM flyway_schema_history WHERE version = '20261230'");
            }

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterRollback = readSchema(admin, tempDb);
                afterRollback.remove("flyway_schema_history");
                assertThat(afterRollback.keySet()).containsExactlyElementsOf(beforeSnap.keySet());
                for (String table : beforeSnap.keySet()) {
                    assertThat(afterRollback.get(table).columns).isEqualTo(beforeSnap.get(table).columns);
                    assertThat(afterRollback.get(table).indexes).isEqualTo(beforeSnap.get(table).indexes);
                }
            }

            // 4) Re-apply 20261230 cleanly and assert zero drift vs initial forward snapshot
            MigrateResult reapply = latestFlyway.migrate();
            assertThat(reapply.success).isTrue();
            assertThat(reapply.migrationsExecuted).isEqualTo(1);
            assertThat(reapply.targetSchemaVersion).isEqualTo("20261230");

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterReapply = readSchema(admin, tempDb);
                afterReapply.remove("flyway_schema_history");
                assertThat(afterReapply.keySet()).containsExactlyElementsOf(afterForward.keySet());
                for (String table : afterForward.keySet()) {
                    assertThat(afterReapply.get(table).columns).isEqualTo(afterForward.get(table).columns);
                    assertThat(afterReapply.get(table).indexes).isEqualTo(afterForward.get(table).indexes);
                }
            }
        } finally {
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
                 Statement st = admin.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            }
        }
    }

    @Test
    void v20261231ForwardRollbackAndReapplyDrillOnIsolatedDatabase() throws Exception {
        String tempDb = "jiakao_flyway_v20261231_drill";
        try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            st.execute("CREATE DATABASE `" + tempDb + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }

        try {
            // 1) Migrate to 20261230 and snapshot (also capture biz_review.uk_student_user baseline)
            Flyway beforeFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261230")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            assertThat(beforeFlyway.migrate().success).isTrue();

            Map<String, TableSnapshot> beforeSnap;
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                beforeSnap = readSchema(admin, tempDb);
                beforeSnap.remove("flyway_schema_history");
            }
            String ukStudentUserBefore = beforeSnap.get("biz_review").indexes.stream()
                    .filter(idx -> idx.startsWith("uk_student_user|"))
                    .findFirst()
                    .orElse(null);
            assertThat(ukStudentUserBefore)
                    .as("biz_review.uk_student_user unique index must exist before V20261231")
                    .isNotNull()
                    .startsWith("uk_student_user|nonUnique=0|");

            // 2) Forward migrate to 20261231 and verify 7 new tables (utf8mb4_unicode_ci) + 5 tables additive cols/indexes + uk_student_user intact
            Flyway latestFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261231")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            MigrateResult forward = latestFlyway.migrate();
            assertThat(forward.success).isTrue();
            assertThat(forward.migrationsExecuted).isEqualTo(1);
            assertThat(forward.targetSchemaVersion).isEqualTo("20261231");

            Set<String> expectedNewTables = Set.of(
                    "sys_media_file",
                    "biz_coach_schedule",
                    "biz_coach_leave",
                    "biz_vehicle",
                    "biz_student_transfer_request",
                    "biz_stage_review",
                    "biz_review_appeal"
            );
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT TABLE_NAME, TABLE_COLLATION FROM information_schema.TABLES WHERE TABLE_SCHEMA = ?")) {
                ps.setString(1, tempDb);
                Map<String, String> collations = new LinkedHashMap<>();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        collations.put(rs.getString(1), rs.getString(2));
                    }
                }
                for (String t : expectedNewTables) {
                    assertThat(collations).containsKey(t);
                    assertThat(collations.get(t)).isEqualTo("utf8mb4_unicode_ci");
                }
            }

            Map<String, TableSnapshot> afterForward;
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                afterForward = readSchema(admin, tempDb);
                afterForward.remove("flyway_schema_history");

                // 5 existing tables additive columns & indexes
                TableSnapshot school = afterForward.get("sys_school");
                assertThat(school).isNotNull();
                assertThat(school.columns).containsKeys(
                        "license_attachment_file_id",
                        "min_hours_subject2",
                        "min_hours_subject3",
                        "strict_hours_enforcement");

                TableSnapshot coach = afterForward.get("sys_coach");
                assertThat(coach).isNotNull();
                assertThat(coach.columns).containsKey("license_attachment_file_id");

                TableSnapshot student = afterForward.get("sys_student");
                assertThat(student).isNotNull();
                assertThat(student.columns).containsKeys(
                        "learning_permit_issue_date",
                        "learning_permit_expire_date",
                        "withdraw_status",
                        "withdrawn_at");
                assertThat(student.indexes).anyMatch(idx -> idx.startsWith("idx_student_permit_expire|"));

                TableSnapshot appointment = afterForward.get("biz_appointment");
                assertThat(appointment).isNotNull();
                assertThat(appointment.columns).containsKeys(
                        "duration_minutes",
                        "appointment_end_time",
                        "vehicle_id");
                assertThat(appointment.indexes)
                        .anyMatch(idx -> idx.startsWith("idx_appt_coach_range|"))
                        .anyMatch(idx -> idx.startsWith("idx_appt_student_range|"))
                        .anyMatch(idx -> idx.startsWith("idx_appt_vehicle_range|"));

                TableSnapshot review = afterForward.get("biz_review");
                assertThat(review).isNotNull();
                assertThat(review.columns).containsKeys("school_reply", "school_reply_by", "school_reply_at");
                assertThat(review.indexes)
                        .as("biz_review.uk_student_user unique index must remain untouched by V20261231")
                        .contains(ukStudentUserBefore);

                // 7 new tables indexes
                assertThat(afterForward.get("sys_media_file").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_media_object_key|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("idx_media_scope_ref|"))
                        .anyMatch(idx -> idx.startsWith("idx_media_uploader|"))
                        .anyMatch(idx -> idx.startsWith("idx_media_bind_expire|"));
                assertThat(afterForward.get("biz_coach_schedule").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_coach_dow_start|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("idx_schedule_school_coach|"));
                assertThat(afterForward.get("biz_coach_leave").indexes)
                        .anyMatch(idx -> idx.startsWith("idx_leave_coach_range|"))
                        .anyMatch(idx -> idx.startsWith("idx_leave_school_status|"));
                assertThat(afterForward.get("biz_vehicle").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_school_plate|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("idx_vehicle_school_status|"))
                        .anyMatch(idx -> idx.startsWith("idx_vehicle_coach|"))
                        .anyMatch(idx -> idx.startsWith("idx_vehicle_expire|"));
                assertThat(afterForward.get("biz_student_transfer_request").indexes)
                        .anyMatch(idx -> idx.startsWith("idx_transfer_school_status|"))
                        .anyMatch(idx -> idx.startsWith("idx_transfer_student|"));
                assertThat(afterForward.get("biz_stage_review").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_stage_review_student_stage|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("idx_stage_review_school|"))
                        .anyMatch(idx -> idx.startsWith("idx_stage_review_coach|"));
                assertThat(afterForward.get("biz_review_appeal").indexes)
                        .anyMatch(idx -> idx.startsWith("idx_appeal_status_time|"))
                        .anyMatch(idx -> idx.startsWith("idx_appeal_school|"))
                        .anyMatch(idx -> idx.startsWith("idx_appeal_target|"));
            }

            // 3) Apply R20261231 rollback script + remove 20261231 history row and assert zero drift vs 20261230
            String rollbackSql = Files.readString(
                    Path.of("..", "database", "migrations", "R20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql"));
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 Statement st = conn.createStatement()) {
                for (String stmt : rollbackSql.split(";")) {
                    String trimmed = stmt.replaceAll("(?m)^--.*$", "").trim();
                    if (!trimmed.isEmpty()) {
                        st.execute(trimmed);
                    }
                }
                st.execute("DELETE FROM flyway_schema_history WHERE version = '20261231'");
            }

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterRollback = readSchema(admin, tempDb);
                afterRollback.remove("flyway_schema_history");
                assertThat(afterRollback.keySet()).containsExactlyElementsOf(beforeSnap.keySet());
                for (String table : beforeSnap.keySet()) {
                    assertThat(afterRollback.get(table).columns).isEqualTo(beforeSnap.get(table).columns);
                    assertThat(afterRollback.get(table).indexes).isEqualTo(beforeSnap.get(table).indexes);
                }
                assertThat(afterRollback.get("biz_review").indexes).contains(ukStudentUserBefore);
            }

            // 4) Re-apply 20261231 cleanly and assert zero drift vs initial forward snapshot
            MigrateResult reapply = latestFlyway.migrate();
            assertThat(reapply.success).isTrue();
            assertThat(reapply.migrationsExecuted).isEqualTo(1);
            assertThat(reapply.targetSchemaVersion).isEqualTo("20261231");

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterReapply = readSchema(admin, tempDb);
                afterReapply.remove("flyway_schema_history");
                assertThat(afterReapply.keySet()).containsExactlyElementsOf(afterForward.keySet());
                for (String table : afterForward.keySet()) {
                    assertThat(afterReapply.get(table).columns).isEqualTo(afterForward.get(table).columns);
                    assertThat(afterReapply.get(table).indexes).isEqualTo(afterForward.get(table).indexes);
                }
                assertThat(afterReapply.get("biz_review").indexes).contains(ukStudentUserBefore);
            }
        } finally {
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
                 Statement st = admin.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            }
        }
    }

    @Test
    void v20261232ForwardRollbackAndReapplyDrillOnIsolatedDatabase() throws Exception {
        String tempDb = "jiakao_flyway_v20261232_drill";
        try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            st.execute("CREATE DATABASE `" + tempDb + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }

        try {
            // 1) Migrate to 20261231 and snapshot (including biz_review.uk_student_user baseline)
            Flyway beforeFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261231")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            assertThat(beforeFlyway.migrate().success).isTrue();

            Map<String, TableSnapshot> beforeSnap;
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                beforeSnap = readSchema(admin, tempDb);
                beforeSnap.remove("flyway_schema_history");
            }
            String ukStudentUserBefore = beforeSnap.get("biz_review").indexes.stream()
                    .filter(idx -> idx.startsWith("uk_student_user|"))
                    .findFirst()
                    .orElse(null);
            assertThat(ukStudentUserBefore)
                    .as("biz_review.uk_student_user unique index must exist before V20261232")
                    .isNotNull()
                    .startsWith("uk_student_user|nonUnique=0|");

            // 2) Forward migrate to 20261232 and verify 8 new tables (utf8mb4_unicode_ci), indexes, biz_enrollment columns, and uk_student_user intact
            Flyway latestFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261232")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            MigrateResult forward = latestFlyway.migrate();
            assertThat(forward.success).isTrue();
            assertThat(forward.migrationsExecuted).isEqualTo(1);
            assertThat(forward.targetSchemaVersion).isEqualTo("20261232");

            Set<String> expectedNewTables = Set.of(
                    "biz_training_package",
                    "biz_agreement_template",
                    "biz_tuition_order",
                    "biz_tuition_bill",
                    "biz_payment_transaction",
                    "biz_training_agreement",
                    "biz_refund_request",
                    "biz_school_ledger"
            );
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT TABLE_NAME, TABLE_COLLATION FROM information_schema.TABLES WHERE TABLE_SCHEMA = ?")) {
                ps.setString(1, tempDb);
                Map<String, String> collations = new LinkedHashMap<>();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        collations.put(rs.getString(1), rs.getString(2));
                    }
                }
                for (String t : expectedNewTables) {
                    assertThat(collations).containsKey(t);
                    assertThat(collations.get(t)).isEqualTo("utf8mb4_unicode_ci");
                }
            }

            Map<String, TableSnapshot> afterForward;
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                afterForward = readSchema(admin, tempDb);
                afterForward.remove("flyway_schema_history");

                TableSnapshot enrollment = afterForward.get("biz_enrollment");
                assertThat(enrollment).isNotNull();
                assertThat(enrollment.columns).containsKeys("order_id", "package_name");
                assertThat(enrollment.indexes).anyMatch(idx -> idx.startsWith("idx_enrollment_order|"));

                TableSnapshot review = afterForward.get("biz_review");
                assertThat(review).isNotNull();
                assertThat(review.indexes)
                        .as("biz_review.uk_student_user unique index must remain untouched by V20261232")
                        .contains(ukStudentUserBefore);

                assertThat(afterForward.get("biz_training_package").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_school_pkg_code|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("idx_pkg_school_status|"));
                assertThat(afterForward.get("biz_agreement_template").indexes)
                        .anyMatch(idx -> idx.startsWith("idx_agr_tpl_school|"));
                assertThat(afterForward.get("biz_tuition_order").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_tuition_order_no|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("idx_order_student|"))
                        .anyMatch(idx -> idx.startsWith("idx_order_school|"));
                assertThat(afterForward.get("biz_tuition_bill").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_bill_no|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("uk_order_phase|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("idx_bill_school_status|"))
                        .anyMatch(idx -> idx.startsWith("idx_bill_student_status|"));
                assertThat(afterForward.get("biz_payment_transaction").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_out_trade_no|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("idx_pay_tx_bill|"))
                        .anyMatch(idx -> idx.startsWith("idx_pay_tx_gateway|"))
                        .anyMatch(idx -> idx.startsWith("idx_pay_tx_reconcile|"));
                assertThat(afterForward.get("biz_training_agreement").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_agreement_no|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("uk_agreement_order|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("idx_agreement_student|"))
                        .anyMatch(idx -> idx.startsWith("idx_agreement_school|"));
                assertThat(afterForward.get("biz_refund_request").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_refund_no|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("idx_refund_school_status|"))
                        .anyMatch(idx -> idx.startsWith("idx_refund_order|"))
                        .anyMatch(idx -> idx.startsWith("idx_refund_student|"));
                assertThat(afterForward.get("biz_school_ledger").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_ledger_no|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("uk_ledger_entry_ref|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("idx_ledger_school_status|"))
                        .anyMatch(idx -> idx.startsWith("idx_ledger_batch|"));
            }

            // 3) Apply R20261232 rollback script + remove 20261232 history row and assert zero drift vs 20261231
            String rollbackSql = Files.readString(
                    Path.of("..", "database", "migrations", "R20261232__saas_pkg3_packages_billing_and_alipay.sql"));
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 Statement st = conn.createStatement()) {
                for (String stmt : rollbackSql.split(";")) {
                    String trimmed = stmt.replaceAll("(?m)^--.*$", "").trim();
                    if (!trimmed.isEmpty()) {
                        st.execute(trimmed);
                    }
                }
                st.execute("DELETE FROM flyway_schema_history WHERE version = '20261232'");
            }

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterRollback = readSchema(admin, tempDb);
                afterRollback.remove("flyway_schema_history");
                assertThat(afterRollback.keySet()).containsExactlyElementsOf(beforeSnap.keySet());
                for (String table : beforeSnap.keySet()) {
                    assertThat(afterRollback.get(table).columns).isEqualTo(beforeSnap.get(table).columns);
                    assertThat(afterRollback.get(table).indexes).isEqualTo(beforeSnap.get(table).indexes);
                }
                assertThat(afterRollback.get("biz_review").indexes).contains(ukStudentUserBefore);
            }

            // 4) Re-apply 20261232 cleanly and assert zero drift vs initial forward snapshot
            MigrateResult reapply = latestFlyway.migrate();
            assertThat(reapply.success).isTrue();
            assertThat(reapply.migrationsExecuted).isEqualTo(1);
            assertThat(reapply.targetSchemaVersion).isEqualTo("20261232");

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterReapply = readSchema(admin, tempDb);
                afterReapply.remove("flyway_schema_history");
                assertThat(afterReapply.keySet()).containsExactlyElementsOf(afterForward.keySet());
                for (String table : afterForward.keySet()) {
                    assertThat(afterReapply.get(table).columns).isEqualTo(afterForward.get(table).columns);
                    assertThat(afterReapply.get(table).indexes).isEqualTo(afterForward.get(table).indexes);
                }
                assertThat(afterReapply.get("biz_review").indexes).contains(ukStudentUserBefore);
            }
        } finally {
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
                 Statement st = admin.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            }
        }
    }

    @Test
    void v20261233ForwardRollbackAndReapplyDrillOnIsolatedDatabase() throws Exception {
        String tempDb = "jiakao_flyway_v20261233_drill";
        try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            st.execute("CREATE DATABASE `" + tempDb + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }

        try {
            // 1) Migrate to 20261232 and snapshot (including biz_review.uk_student_user baseline)
            Flyway beforeFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261232")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            assertThat(beforeFlyway.migrate().success).isTrue();

            Map<String, TableSnapshot> beforeSnap;
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                beforeSnap = readSchema(admin, tempDb);
                beforeSnap.remove("flyway_schema_history");
            }
            String ukStudentUserBefore = beforeSnap.get("biz_review").indexes.stream()
                    .filter(idx -> idx.startsWith("uk_student_user|"))
                    .findFirst()
                    .orElse(null);
            assertThat(ukStudentUserBefore)
                    .as("biz_review.uk_student_user unique index must exist before V20261233")
                    .isNotNull()
                    .startsWith("uk_student_user|nonUnique=0|");

            // 2) Forward migrate to 20261233 and verify 4 new tables (utf8mb4_unicode_ci), indexes, biz_question columns/count=0, and uk_student_user intact
            Flyway latestFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261233")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            MigrateResult forward = latestFlyway.migrate();
            assertThat(forward.success).isTrue();
            assertThat(forward.migrationsExecuted).isEqualTo(1);
            assertThat(forward.targetSchemaVersion).isEqualTo("20261233");

            Set<String> expectedNewTables = Set.of(
                    "biz_practice_progress",
                    "biz_study_checkin",
                    "biz_external_reminder_pref",
                    "biz_external_reminder_log"
            );
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT TABLE_NAME, TABLE_COLLATION FROM information_schema.TABLES WHERE TABLE_SCHEMA = ?")) {
                ps.setString(1, tempDb);
                Map<String, String> collations = new LinkedHashMap<>();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        collations.put(rs.getString(1), rs.getString(2));
                    }
                }
                for (String t : expectedNewTables) {
                    assertThat(collations).containsKey(t);
                    assertThat(collations.get(t)).isEqualTo("utf8mb4_unicode_ci");
                }
                try (Statement st = conn.createStatement();
                     ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM biz_question")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isZero();
                }
            }

            Map<String, TableSnapshot> afterForward;
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                afterForward = readSchema(admin, tempDb);
                afterForward.remove("flyway_schema_history");

                TableSnapshot question = afterForward.get("biz_question");
                assertThat(question).isNotNull();
                assertThat(question.columns).containsKeys("license_types", "region_code", "special_topic");
                assertThat(question.indexes)
                        .anyMatch(idx -> idx.startsWith("idx_question_subject_topic|"))
                        .anyMatch(idx -> idx.startsWith("idx_question_region|"));

                TableSnapshot review = afterForward.get("biz_review");
                assertThat(review).isNotNull();
                assertThat(review.indexes)
                        .as("biz_review.uk_student_user unique index must remain untouched by V20261233")
                        .contains(ukStudentUserBefore);

                assertThat(afterForward.get("biz_practice_progress").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_progress_user_scope|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("idx_progress_user_updated|"));
                assertThat(afterForward.get("biz_study_checkin").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_checkin_user_date|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("idx_checkin_date|"));
                assertThat(afterForward.get("biz_external_reminder_pref").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_ext_pref_user|nonUnique=0|"));
                assertThat(afterForward.get("biz_external_reminder_log").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_ext_reminder_dedup|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("idx_ext_log_user_time|"));
            }

            // 3) Apply R20261233 rollback script + remove 20261233 history row and assert zero drift vs 20261232
            String rollbackSql = Files.readString(
                    Path.of("..", "database", "migrations", "R20261233__saas_pkg4_multi_license_sim_mobile_pwa.sql"));
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 Statement st = conn.createStatement()) {
                for (String stmt : rollbackSql.split(";")) {
                    String trimmed = stmt.replaceAll("(?m)^--.*$", "").trim();
                    if (!trimmed.isEmpty()) {
                        st.execute(trimmed);
                    }
                }
                st.execute("DELETE FROM flyway_schema_history WHERE version = '20261233'");
            }

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterRollback = readSchema(admin, tempDb);
                afterRollback.remove("flyway_schema_history");
                assertThat(afterRollback.keySet()).containsExactlyElementsOf(beforeSnap.keySet());
                for (String table : beforeSnap.keySet()) {
                    assertThat(afterRollback.get(table).columns).isEqualTo(beforeSnap.get(table).columns);
                    assertThat(afterRollback.get(table).indexes).isEqualTo(beforeSnap.get(table).indexes);
                }
                assertThat(afterRollback.get("biz_review").indexes).contains(ukStudentUserBefore);
            }

            // 4) Re-apply 20261233 cleanly and assert zero drift vs initial forward snapshot
            MigrateResult reapply = latestFlyway.migrate();
            assertThat(reapply.success).isTrue();
            assertThat(reapply.migrationsExecuted).isEqualTo(1);
            assertThat(reapply.targetSchemaVersion).isEqualTo("20261233");

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterReapply = readSchema(admin, tempDb);
                afterReapply.remove("flyway_schema_history");
                assertThat(afterReapply.keySet()).containsExactlyElementsOf(afterForward.keySet());
                for (String table : afterForward.keySet()) {
                    assertThat(afterReapply.get(table).columns).isEqualTo(afterForward.get(table).columns);
                    assertThat(afterReapply.get(table).indexes).isEqualTo(afterForward.get(table).indexes);
                }
                assertThat(afterReapply.get("biz_review").indexes).contains(ukStudentUserBefore);
            }
        } finally {
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
                 Statement st = admin.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            }
        }
    }

    @Test
    void v20261234ForwardRollbackAndReapplyDrillOnIsolatedDatabase() throws Exception {
        String tempDb = "jiakao_flyway_v20261234_drill";
        try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            st.execute("CREATE DATABASE `" + tempDb + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }

        try {
            // 1) Migrate to 20261233 and snapshot (including biz_review.uk_student_user baseline)
            Flyway beforeFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261233")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            assertThat(beforeFlyway.migrate().success).isTrue();

            Map<String, TableSnapshot> beforeSnap;
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                beforeSnap = readSchema(admin, tempDb);
                beforeSnap.remove("flyway_schema_history");
            }
            String ukStudentUserBefore = beforeSnap.get("biz_review").indexes.stream()
                    .filter(idx -> idx.startsWith("uk_student_user|"))
                    .findFirst()
                    .orElse(null);
            assertThat(ukStudentUserBefore)
                    .as("biz_review.uk_student_user unique index must exist before V20261234")
                    .isNotNull()
                    .startsWith("uk_student_user|nonUnique=0|");

            // 2) Forward migrate to 20261234 and verify 5 new tables (utf8mb4_unicode_ci), indexes, and uk_student_user intact
            Flyway latestFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261234")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            MigrateResult forward = latestFlyway.migrate();
            assertThat(forward.success).isTrue();
            assertThat(forward.migrationsExecuted).isEqualTo(1);
            assertThat(forward.targetSchemaVersion).isEqualTo("20261234");

            Set<String> expectedNewTables = Set.of(
                    "sys_ai_finops_config",
                    "sys_ai_model_pricing",
                    "biz_ai_usage_ledger",
                    "biz_ai_eval_run",
                    "biz_ai_eval_case_result"
            );
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT TABLE_NAME, TABLE_COLLATION FROM information_schema.TABLES WHERE TABLE_SCHEMA = ?")) {
                ps.setString(1, tempDb);
                Map<String, String> collations = new LinkedHashMap<>();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        collations.put(rs.getString(1), rs.getString(2));
                    }
                }
                for (String t : expectedNewTables) {
                    assertThat(collations).containsKey(t);
                    assertThat(collations.get(t)).isEqualTo("utf8mb4_unicode_ci");
                }
            }

            Map<String, TableSnapshot> afterForward;
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                afterForward = readSchema(admin, tempDb);
                afterForward.remove("flyway_schema_history");

                TableSnapshot review = afterForward.get("biz_review");
                assertThat(review).isNotNull();
                assertThat(review.indexes)
                        .as("biz_review.uk_student_user unique index must remain untouched by V20261234")
                        .contains(ukStudentUserBefore);

                assertThat(afterForward.get("sys_ai_finops_config").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_finops_config_key|nonUnique=0|"));
                assertThat(afterForward.get("sys_ai_model_pricing").indexes)
                        .anyMatch(idx -> idx.startsWith("uk_finops_pricing_pattern|nonUnique=0|"))
                        .anyMatch(idx -> idx.startsWith("idx_finops_pricing_tier|"));
                assertThat(afterForward.get("biz_ai_usage_ledger").indexes)
                        .anyMatch(idx -> idx.startsWith("idx_finops_ledger_date_role|"))
                        .anyMatch(idx -> idx.startsWith("idx_finops_ledger_feature_date|"))
                        .anyMatch(idx -> idx.startsWith("idx_finops_ledger_run|"));
                assertThat(afterForward.get("biz_ai_eval_run").indexes)
                        .anyMatch(idx -> idx.startsWith("idx_eval_run_status_time|"))
                        .anyMatch(idx -> idx.startsWith("idx_eval_run_creator|"));
                assertThat(afterForward.get("biz_ai_eval_case_result").indexes)
                        .anyMatch(idx -> idx.startsWith("idx_eval_case_run_arm|"));
            }

            // 3) Apply R20261234 rollback script + remove 20261234 history row and assert zero drift vs 20261233
            String rollbackSql = Files.readString(
                    Path.of("..", "database", "migrations", "R20261234__saas_pkg5_finops_eval_and_rag.sql"));
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 Statement st = conn.createStatement()) {
                for (String stmt : rollbackSql.split(";")) {
                    String trimmed = stmt.replaceAll("(?m)^--.*$", "").trim();
                    if (!trimmed.isEmpty()) {
                        st.execute(trimmed);
                    }
                }
                st.execute("DELETE FROM flyway_schema_history WHERE version = '20261234'");
            }

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterRollback = readSchema(admin, tempDb);
                afterRollback.remove("flyway_schema_history");
                assertThat(afterRollback.keySet()).containsExactlyElementsOf(beforeSnap.keySet());
                for (String table : beforeSnap.keySet()) {
                    assertThat(afterRollback.get(table).columns).isEqualTo(beforeSnap.get(table).columns);
                    assertThat(afterRollback.get(table).indexes).isEqualTo(beforeSnap.get(table).indexes);
                }
                assertThat(afterRollback.get("biz_review").indexes).contains(ukStudentUserBefore);
            }

            // 4) Re-apply 20261234 cleanly and assert zero drift vs initial forward snapshot
            MigrateResult reapply = latestFlyway.migrate();
            assertThat(reapply.success).isTrue();
            assertThat(reapply.migrationsExecuted).isEqualTo(1);
            assertThat(reapply.targetSchemaVersion).isEqualTo("20261234");

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterReapply = readSchema(admin, tempDb);
                afterReapply.remove("flyway_schema_history");
                assertThat(afterReapply.keySet()).containsExactlyElementsOf(afterForward.keySet());
                for (String table : afterForward.keySet()) {
                    assertThat(afterReapply.get(table).columns).isEqualTo(afterForward.get(table).columns);
                    assertThat(afterReapply.get(table).indexes).isEqualTo(afterForward.get(table).indexes);
                }
                assertThat(afterReapply.get("biz_review").indexes).contains(ukStudentUserBefore);
            }
        } finally {
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
                 Statement st = admin.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            }
        }
    }

    @Test
    void v20261235ForwardRollbackAndReapplyDrillOnIsolatedDatabase() throws Exception {
        String tempDb = "jiakao_flyway_v20261235_drill";
        try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            st.execute("CREATE DATABASE `" + tempDb + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }

        try {
            // 1) Migrate to 20261234 and snapshot (including biz_review.uk_student_user baseline)
            Flyway beforeFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261234")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            assertThat(beforeFlyway.migrate().success).isTrue();

            Map<String, TableSnapshot> beforeSnap;
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                beforeSnap = readSchema(admin, tempDb);
                beforeSnap.remove("flyway_schema_history");
            }
            String ukStudentUserBefore = beforeSnap.get("biz_review").indexes.stream()
                    .filter(idx -> idx.startsWith("uk_student_user|"))
                    .findFirst()
                    .orElse(null);
            assertThat(ukStudentUserBefore)
                    .as("biz_review.uk_student_user unique index must exist before V20261235")
                    .isNotNull()
                    .startsWith("uk_student_user|nonUnique=0|");

            // 2) Forward migrate to 20261235 and verify 2 new archive tables (utf8mb4_unicode_ci), lease columns, and lifecycle indexes
            Flyway latestFlyway = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("classpath:db/migration")
                    .target("20261235")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .load();
            MigrateResult forward = latestFlyway.migrate();
            assertThat(forward.success).isTrue();
            assertThat(forward.migrationsExecuted).isEqualTo(1);
            assertThat(forward.targetSchemaVersion).isEqualTo("20261235");

            Set<String> expectedNewTables = Set.of(
                    "biz_ai_agent_run_archive",
                    "biz_chat_message_archive"
            );
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT TABLE_NAME, TABLE_COLLATION FROM information_schema.TABLES WHERE TABLE_SCHEMA = ?")) {
                ps.setString(1, tempDb);
                Map<String, String> collations = new LinkedHashMap<>();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        collations.put(rs.getString(1), rs.getString(2));
                    }
                }
                for (String t : expectedNewTables) {
                    assertThat(collations).containsKey(t);
                    assertThat(collations.get(t)).isEqualTo("utf8mb4_unicode_ci");
                }
            }

            Map<String, TableSnapshot> afterForward;
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                afterForward = readSchema(admin, tempDb);
                afterForward.remove("flyway_schema_history");

                TableSnapshot agentRun = afterForward.get("biz_ai_agent_run");
                assertThat(agentRun).isNotNull();
                assertThat(agentRun.columns).containsKeys("lease_owner", "lease_heartbeat_at", "lease_expires_at");
                assertThat(agentRun.indexes)
                        .anyMatch(idx -> idx.startsWith("idx_ai_agent_run_lease|"))
                        .anyMatch(idx -> idx.startsWith("idx_ai_agent_run_lifecycle|"));

                assertThat(afterForward.get("biz_alert_notification").indexes)
                        .anyMatch(idx -> idx.startsWith("idx_alert_status_time|"));
                assertThat(afterForward.get("biz_chat_message").indexes)
                        .anyMatch(idx -> idx.startsWith("idx_chat_msg_create_time|"));
                assertThat(afterForward.get("sys_refresh_token").indexes)
                        .anyMatch(idx -> idx.startsWith("idx_refresh_revoked_time|"));
                assertThat(afterForward.get("biz_ai_agent_run_archive").indexes)
                        .anyMatch(idx -> idx.startsWith("idx_agent_archive_owner|"))
                        .anyMatch(idx -> idx.startsWith("idx_agent_archive_at|"));
                assertThat(afterForward.get("biz_chat_message_archive").indexes)
                        .anyMatch(idx -> idx.startsWith("idx_chat_archive_conv|"))
                        .anyMatch(idx -> idx.startsWith("idx_chat_archive_at|"));

                TableSnapshot review = afterForward.get("biz_review");
                assertThat(review).isNotNull();
                assertThat(review.indexes)
                        .as("biz_review.uk_student_user unique index must remain untouched by V20261235")
                        .contains(ukStudentUserBefore);
            }

            // 3) Apply R20261235 rollback script + remove 20261235 history row and assert zero drift vs 20261234
            String rollbackSql = Files.readString(
                    Path.of("..", "database", "migrations", "R20261235__saas_pkg6_scaling_lease_and_lifecycle.sql"));
            try (Connection conn = DriverManager.getConnection(jdbcUrl(tempDb), USER, PASSWORD);
                 Statement st = conn.createStatement()) {
                for (String stmt : rollbackSql.split(";")) {
                    String trimmed = stmt.replaceAll("(?m)^--.*$", "").trim();
                    if (!trimmed.isEmpty()) {
                        st.execute(trimmed);
                    }
                }
                st.execute("DELETE FROM flyway_schema_history WHERE version = '20261235'");
            }

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterRollback = readSchema(admin, tempDb);
                afterRollback.remove("flyway_schema_history");
                assertThat(afterRollback.keySet()).containsExactlyElementsOf(beforeSnap.keySet());
                for (String table : beforeSnap.keySet()) {
                    assertThat(afterRollback.get(table).columns).isEqualTo(beforeSnap.get(table).columns);
                    assertThat(afterRollback.get(table).indexes).isEqualTo(beforeSnap.get(table).indexes);
                }
                assertThat(afterRollback.get("biz_review").indexes).contains(ukStudentUserBefore);
            }

            // 4) Re-apply 20261235 cleanly and assert zero drift vs initial forward snapshot
            MigrateResult reapply = latestFlyway.migrate();
            assertThat(reapply.success).isTrue();
            assertThat(reapply.migrationsExecuted).isEqualTo(1);
            assertThat(reapply.targetSchemaVersion).isEqualTo("20261235");

            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD)) {
                Map<String, TableSnapshot> afterReapply = readSchema(admin, tempDb);
                afterReapply.remove("flyway_schema_history");
                assertThat(afterReapply.keySet()).containsExactlyElementsOf(afterForward.keySet());
                for (String table : afterForward.keySet()) {
                    assertThat(afterReapply.get(table).columns).isEqualTo(afterForward.get(table).columns);
                    assertThat(afterReapply.get(table).indexes).isEqualTo(afterForward.get(table).indexes);
                }
                assertThat(afterReapply.get("biz_review").indexes).contains(ukStudentUserBefore);
            }
        } finally {
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
                 Statement st = admin.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            }
        }
    }

    @Test
    void checksumMismatchAndBrokenSqlFailFast(@TempDir Path tempDir) throws Exception {
        String tempDb = "jiakao_flyway_failure_verify";
        try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
             Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            st.execute("CREATE DATABASE `" + tempDb + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }

        try {
            Path v1 = tempDir.resolve("V1__init.sql");
            Files.writeString(v1, "CREATE TABLE t_ok (id INT PRIMARY KEY);\n");

            Flyway first = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("filesystem:" + tempDir.toAbsolutePath())
                    .validateOnMigrate(true)
                    .load();
            assertThat(first.migrate().success).isTrue();

            // Tamper with applied migration -> checksum conflict must fail fast
            Files.writeString(v1, "CREATE TABLE t_ok (id INT PRIMARY KEY, extra INT);\n");
            Flyway tampered = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("filesystem:" + tempDir.toAbsolutePath())
                    .validateOnMigrate(true)
                    .load();
            assertThatThrownBy(tampered::migrate)
                    .isInstanceOf(FlywayException.class)
                    .hasMessageContaining("checksum");

            // Restore v1 and add broken V2 -> SQL error must fail fast
            Files.writeString(v1, "CREATE TABLE t_ok (id INT PRIMARY KEY);\n");
            Files.writeString(tempDir.resolve("V2__broken.sql"), "ALTER TABLE non_existent_table ADD COLUMN x INT;\n");
            Flyway broken = Flyway.configure()
                    .dataSource(jdbcUrl(tempDb), USER, PASSWORD)
                    .locations("filesystem:" + tempDir.toAbsolutePath())
                    .validateOnMigrate(true)
                    .load();
            assertThatThrownBy(broken::migrate)
                    .isInstanceOf(FlywayException.class);
        } finally {
            try (Connection admin = DriverManager.getConnection(jdbcUrl(""), USER, PASSWORD);
                 Statement st = admin.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS `" + tempDb + "`");
            }
        }
    }

    private Map<String, TableSnapshot> readSchema(Connection conn, String schema) throws Exception {
        Map<String, TableSnapshot> tables = new TreeMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT " +
                        "FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = ? ORDER BY TABLE_NAME, ORDINAL_POSITION")) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String table = rs.getString(1);
                    TableSnapshot snap = tables.computeIfAbsent(table, k -> new TableSnapshot());
                    snap.columns.put(rs.getString(2),
                            rs.getString(3) + "|null=" + rs.getString(4) + "|def=" + rs.getString(5));
                }
            }
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT TABLE_NAME, INDEX_NAME, NON_UNIQUE, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX SEPARATOR ',') " +
                        "FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = ? " +
                        "GROUP BY TABLE_NAME, INDEX_NAME, NON_UNIQUE ORDER BY TABLE_NAME, INDEX_NAME")) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    TableSnapshot snap = tables.computeIfAbsent(rs.getString(1), k -> new TableSnapshot());
                    snap.indexes.add(rs.getString(2) + "|nonUnique=" + rs.getInt(3) + "|cols=" + rs.getString(4));
                }
            }
        }
        return tables;
    }

    private static final class TableSnapshot {
        final Map<String, String> columns = new LinkedHashMap<>();
        final Set<String> indexes = new LinkedHashSet<>();
    }
}
