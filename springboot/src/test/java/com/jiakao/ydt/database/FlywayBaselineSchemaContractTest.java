package com.jiakao.ydt.database;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-02B FR-2B-01 / AC-2B-01 / AC-2B-10:
 * Verifies the mechanically extracted schema-only baseline migration and Flyway version uniqueness.
 */
class FlywayBaselineSchemaContractTest {

    private static final Path MAIN_SQL = Path.of("..", "database", "jiakao_yidiantong.sql");
    private static final Path MIGRATIONS_DIR = Path.of("..", "database", "migrations");
    private static final Path BASELINE_SQL = MIGRATIONS_DIR.resolve("V20260101__baseline_schema.sql");
    private static final Path GENERATOR_SCRIPT = Path.of("..", "database", "tools", "extract_baseline_schema.py");
    private static final Pattern CREATE_TABLE_NAME = Pattern.compile("(?m)^CREATE TABLE `([^`]+)`");
    private static final Pattern VERSIONED_FILE = Pattern.compile("^V([0-9]+(?:[._][0-9]+)*)__.+\\.sql$");

    @Test
    void baselineGeneratorAndSchemaOnlyBaselineMigrationExist() {
        assertThat(GENERATOR_SCRIPT).exists().isRegularFile();
        assertThat(BASELINE_SQL).exists().isRegularFile();
    }

    @Test
    void baselineSchemaMatchesMainDumpTableListExactlyAndExcludesDataOrDestructiveStatements() throws IOException {
        String mainSql = Files.readString(MAIN_SQL);
        String baselineSql = Files.readString(BASELINE_SQL);

        List<String> mainTables = extractCreateTableNames(mainSql);
        List<String> baselineTables = extractCreateTableNames(baselineSql);

        assertThat(mainTables).hasSize(16);
        assertThat(baselineTables).containsExactlyElementsOf(mainTables);

        assertThat(baselineSql)
                .doesNotContainIgnoringCase("INSERT INTO")
                .doesNotContainIgnoringCase("DROP TABLE")
                .doesNotContainIgnoringCase("SET FOREIGN_KEY_CHECKS")
                .doesNotContainIgnoringCase("SET NAMES")
                .doesNotContainIgnoringCase("ALTER TABLE")
                .doesNotContainIgnoringCase("Navicat");
    }

    @Test
    void allVersionedMigrationsHaveUniqueFlywayVersionsAndBaselineIsEarliest() throws IOException {
        List<String> files;
        try (Stream<Path> stream = Files.list(MIGRATIONS_DIR)) {
            files = stream
                    .map(p -> p.getFileName().toString())
                    .filter(name -> name.startsWith("V") && name.endsWith(".sql"))
                    .sorted()
                    .toList();
        }

        assertThat(files).isNotEmpty();
        assertThat(files.get(0)).isEqualTo("V20260101__baseline_schema.sql");

        Set<String> seenVersions = new HashSet<>();
        for (String file : files) {
            Matcher m = VERSIONED_FILE.matcher(file);
            assertThat(m.matches())
                    .as("Migration filename %s must follow Flyway V<version>__<desc>.sql", file)
                    .isTrue();
            String normalizedVersion = m.group(1).replace('_', '.');
            assertThat(seenVersions.add(normalizedVersion))
                    .as("Duplicate Flyway version %s found in %s", normalizedVersion, file)
                    .isTrue();
        }
        assertThat(seenVersions).hasSize(files.size());
    }

    @Test
    void noProductionJavaCodeExecutesStartupAlterTableDdl() throws IOException {
        Path mainJava = Path.of("src", "main", "java");
        assertThat(mainJava.resolve("com/jiakao/ydt/config/ExamRouteSchemaInitializer.java"))
                .as("ExamRouteSchemaInitializer must be retired once Flyway manages schema (AC-2B-02)")
                .doesNotExist();

        try (Stream<Path> walk = Files.walk(mainJava)) {
            List<String> offenders = new ArrayList<>();
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                String content = Files.readString(file);
                if (content.toUpperCase().contains("ALTER TABLE")) {
                    offenders.add(mainJava.relativize(file).toString());
                }
            }
            assertThat(offenders)
                    .as("Production Java code must not run startup/runtime ALTER TABLE DDL (FR-2B-01 / AC-2B-02)")
                    .isEmpty();
        }
    }

    private List<String> extractCreateTableNames(String sql) {
        List<String> names = new ArrayList<>();
        Matcher matcher = CREATE_TABLE_NAME.matcher(sql);
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        return names;
    }
}
