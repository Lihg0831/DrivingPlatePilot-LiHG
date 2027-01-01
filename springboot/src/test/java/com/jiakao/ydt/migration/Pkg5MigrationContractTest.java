package com.jiakao.ydt.migration;

import com.jiakao.ydt.YdtApplication;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 包 5 迁移、Mapper 扫描与配置契约测试（AC-S5-01、AC-S5-08、AC-S5-09、AC-S5-11）。
 */
class Pkg5MigrationContractTest {

    private static final Path MIGRATIONS_DIR = Path.of("..", "database", "migrations");
    private static final Path V_SQL = MIGRATIONS_DIR.resolve("V20261234__saas_pkg5_finops_eval_and_rag.sql");
    private static final Path R_SQL = MIGRATIONS_DIR.resolve("R20261234__saas_pkg5_finops_eval_and_rag.sql");

    @Test
    void v20261234AndR20261234EnforceAdditiveFiveTablesUtf8mb4ZeroForeignKeysZeroInsertAndReverseDrop() throws IOException {
        assertThat(V_SQL).exists().isRegularFile();
        assertThat(R_SQL).exists().isRegularFile();

        String vSql = Files.readString(V_SQL, StandardCharsets.UTF_8);
        String rSql = Files.readString(R_SQL, StandardCharsets.UTF_8);

        List<String> expectedTables = List.of(
                "sys_ai_finops_config",
                "sys_ai_model_pricing",
                "biz_ai_usage_ledger",
                "biz_ai_eval_run",
                "biz_ai_eval_case_result"
        );
        for (String table : expectedTables) {
            assertThat(vSql).contains("CREATE TABLE IF NOT EXISTS `" + table + "`");
            assertThat(rSql).contains("DROP TABLE IF EXISTS `" + table + "`");
        }

        Matcher engineMatcher = Pattern.compile("\\) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci").matcher(vSql);
        int engineCount = 0;
        while (engineMatcher.find()) {
            engineCount++;
        }
        assertThat(engineCount).isEqualTo(5);

        String vSqlNoComments = vSql.replaceAll("(?m)^--.*$", "");
        assertThat(vSqlNoComments)
                .doesNotContainIgnoringCase("FOREIGN KEY")
                .doesNotContainIgnoringCase("INSERT INTO")
                .doesNotContainIgnoringCase("ALTER TABLE")
                .doesNotContainIgnoringCase("biz_review");

        int dropCasePos = rSql.indexOf("DROP TABLE IF EXISTS `biz_ai_eval_case_result`");
        int dropRunPos = rSql.indexOf("DROP TABLE IF EXISTS `biz_ai_eval_run`");
        int dropLedgerPos = rSql.indexOf("DROP TABLE IF EXISTS `biz_ai_usage_ledger`");
        int dropPricingPos = rSql.indexOf("DROP TABLE IF EXISTS `sys_ai_model_pricing`");
        int dropConfigPos = rSql.indexOf("DROP TABLE IF EXISTS `sys_ai_finops_config`");
        assertThat(dropCasePos).isGreaterThan(-1);
        assertThat(dropRunPos).isGreaterThan(dropCasePos);
        assertThat(dropLedgerPos).isGreaterThan(dropRunPos);
        assertThat(dropPricingPos).isGreaterThan(dropLedgerPos);
        assertThat(dropConfigPos).isGreaterThan(dropPricingPos);
    }

    @Test
    void ydtApplicationScansFinopsAndEvalArenaMappers() {
        MapperScan scan = YdtApplication.class.getAnnotation(MapperScan.class);
        assertThat(scan).isNotNull();
        assertThat(scan.value()).contains(
                "com.jiakao.ydt.finops.mapper",
                "com.jiakao.ydt.evalarena.mapper"
        );
    }

    @Test
    @SuppressWarnings("unchecked")
    void profileConfigsIsolateSandboxDefaultFalseAndSetApprovedPkg5Defaults() throws IOException {
        Path resourcesDir = Path.of("src", "main", "resources");
        String appYml = Files.readString(resourcesDir.resolve("application.yml"), StandardCharsets.UTF_8);
        String devYml = Files.readString(resourcesDir.resolve("application-dev.yml"), StandardCharsets.UTF_8);
        String demoYml = Files.readString(resourcesDir.resolve("application-demo.yml"), StandardCharsets.UTF_8);

        assertThat(appYml)
                .contains("enabled: ${APP_SANDBOX_ENABLED:false}")
                .contains("provider: ${RAG_VECTOR_STORE_PROVIDER:qdrant}")
                .contains("enabled: ${AI_FINOPS_ENABLED:true}")
                .contains("enabled: ${AI_FINOPS_TIERING_ENABLED:true}")
                .contains("enabled: ${AI_AGENT_MODEL_TIERING_ENABLED:true}");

        for (String profileYaml : List.of(devYml, demoYml)) {
            Map<String, Object> parsed = new Yaml().load(profileYaml);
            Map<String, Object> app = (Map<String, Object>) parsed.get("app");
            Map<String, Object> sandbox = (Map<String, Object>) app.get("sandbox");
            assertThat(sandbox.get("enabled")).isEqualTo(Boolean.TRUE);
        }
    }
}
