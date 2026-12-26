package com.jiakao.ydt.reviewinsight;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.jiakao.ydt.YdtApplication;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;

import java.io.IOException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class ReviewInsightMigrationContractTest {

    private static final Path MIGRATIONS_DIR = Path.of("..", "database", "migrations");
    private static final Path FORWARD_SQL = MIGRATIONS_DIR.resolve("V20261227__ai_review_insight_cache.sql");
    private static final Path ROLLBACK_SQL = MIGRATIONS_DIR.resolve("R20261227__ai_review_insight_cache.sql");

    @Test
    void forwardMigrationCreatesUtf8mb4ReviewInsightCacheTableAdditively() throws IOException {
        assertThat(FORWARD_SQL).exists().isRegularFile();
        String sql = Files.readString(FORWARD_SQL);
        assertThat(sql)
                .containsIgnoringCase("CREATE TABLE IF NOT EXISTS `biz_ai_review_insight`")
                .containsIgnoringCase("`target_type` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL")
                .containsIgnoringCase("`target_id` bigint NOT NULL")
                .containsIgnoringCase("`review_count` int NOT NULL DEFAULT 0")
                .containsIgnoringCase("`text_review_count` int NOT NULL DEFAULT 0")
                .containsIgnoringCase("`avg_stars` decimal(3,2) NOT NULL DEFAULT 0.00")
                .containsIgnoringCase("`last_review_id` bigint NULL DEFAULT NULL")
                .containsIgnoringCase("`source_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL")
                .containsIgnoringCase("`summary_text` varchar(300)")
                .containsIgnoringCase("`dimensions_json` text")
                .containsIgnoringCase("`pros_json` text")
                .containsIgnoringCase("`cons_json` text")
                .containsIgnoringCase("`ai_generated` tinyint NOT NULL DEFAULT 0")
                .containsIgnoringCase("`model_name` varchar(64)")
                .containsIgnoringCase("`generated_at` datetime NOT NULL")
                .containsIgnoringCase("UNIQUE INDEX `uk_review_insight_target`(`target_type` ASC, `target_id` ASC)")
                .containsIgnoringCase("INDEX `idx_review_insight_updated`(`update_time` DESC)")
                .containsIgnoringCase("utf8mb4_unicode_ci")
                .doesNotContainIgnoringCase("DROP TABLE")
                .doesNotContainIgnoringCase("DROP COLUMN")
                .doesNotContainIgnoringCase("TRUNCATE");
    }

    @Test
    void rollbackMigrationDropsOnlyReviewInsightCacheTable() throws IOException {
        assertThat(ROLLBACK_SQL).exists().isRegularFile();
        String sql = Files.readString(ROLLBACK_SQL).replace("\r\n", "\n");
        String statements = sql.lines()
                .map(String::strip)
                .filter(line -> !line.isEmpty() && !line.startsWith("--"))
                .collect(Collectors.joining("\n"));
        assertThat(statements).isEqualTo("DROP TABLE IF EXISTS `biz_ai_review_insight`;");
    }

    @Test
    void applicationMapperScanIncludesReviewInsightMapperPackage() {
        MapperScan scan = YdtApplication.class.getAnnotation(MapperScan.class);
        assertThat(scan).isNotNull();
        assertThat(scan.value()).contains("com.jiakao.ydt.reviewinsight.mapper");
    }

    @Test
    void entityAndUpsertMapperMatchMigrationContract() throws Exception {
        Class<?> entityType = Class.forName("com.jiakao.ydt.reviewinsight.entity.BizAiReviewInsight");
        MybatisConfiguration configuration = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "review-insight-contract");
        assistant.setCurrentNamespace(ReviewInsightMigrationContractTest.class.getName());
        TableInfo tableInfo = TableInfoHelper.initTableInfo(assistant, entityType);

        assertThat(tableInfo.getTableName()).isEqualTo("biz_ai_review_insight");
        assertThat(tableInfo.getIdType().name()).isEqualTo("AUTO");
        assertThat(tableInfo.getKeyProperty()).isEqualTo("id");

        Map<String, Class<?>> actualFields = Arrays.stream(entityType.getDeclaredFields())
                .filter(f -> !f.isSynthetic())
                .collect(Collectors.toMap(
                        f -> f.getName(),
                        f -> f.getType(),
                        (a, b) -> a,
                        LinkedHashMap::new));
        assertThat(actualFields).containsExactlyInAnyOrderEntriesOf(Map.ofEntries(
                Map.entry("id", Long.class),
                Map.entry("targetType", String.class),
                Map.entry("targetId", Long.class),
                Map.entry("reviewCount", Integer.class),
                Map.entry("textReviewCount", Integer.class),
                Map.entry("avgStars", BigDecimal.class),
                Map.entry("lastReviewId", Long.class),
                Map.entry("sourceHash", String.class),
                Map.entry("summaryText", String.class),
                Map.entry("dimensionsJson", String.class),
                Map.entry("prosJson", String.class),
                Map.entry("consJson", String.class),
                Map.entry("aiGenerated", Integer.class),
                Map.entry("modelName", String.class),
                Map.entry("generatedAt", LocalDateTime.class),
                Map.entry("createTime", LocalDateTime.class),
                Map.entry("updateTime", LocalDateTime.class)));

        Class<?> mapperType = Class.forName("com.jiakao.ydt.reviewinsight.mapper.BizAiReviewInsightMapper");
        Method upsertMethod = mapperType.getMethod("upsertInsight", entityType);
        Insert insert = upsertMethod.getAnnotation(Insert.class);
        assertThat(insert).isNotNull();
        String sql = String.join(" ", insert.value());
        assertThat(sql)
                .containsIgnoringCase("INSERT INTO biz_ai_review_insight")
                .containsIgnoringCase("ON DUPLICATE KEY UPDATE")
                .containsIgnoringCase("VALUES(source_hash) = source_hash")
                .containsIgnoringCase("ai_generated = 1")
                .containsIgnoringCase("VALUES(ai_generated) = 0");

        // Ensure source_hash and ai_generated are updated AFTER protected content columns
        // so MySQL left-to-right ON DUPLICATE KEY UPDATE evaluation sees original values.
        String updatePart = sql.substring(sql.toUpperCase().indexOf("ON DUPLICATE KEY UPDATE"));
        int summaryIdx = updatePart.indexOf("summary_text");
        int aiGenAssignIdx = updatePart.indexOf("ai_generated = IF");
        int hashAssignIdx = updatePart.indexOf("source_hash = VALUES(source_hash)");
        assertThat(summaryIdx).isGreaterThan(0);
        assertThat(aiGenAssignIdx).isGreaterThan(summaryIdx);
        assertThat(hashAssignIdx).isGreaterThan(aiGenAssignIdx);
    }
}
