package com.jiakao.ydt.feedbackai;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.jiakao.ydt.feedback.entity.BizPlatformFeedback;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FeedbackAiMigrationContractTest {

    private static final Path MIGRATIONS_DIR = Path.of("..", "database", "migrations");
    private static final Path FORWARD_SQL = MIGRATIONS_DIR.resolve("V20261228__feedback_ai_triage_metadata.sql");
    private static final Path ROLLBACK_SQL = MIGRATIONS_DIR.resolve("R20261228__feedback_ai_triage_metadata.sql");

    @Test
    void forwardMigrationAddsSixNullableColumnsAndClusterIndexAdditively() throws IOException {
        assertThat(FORWARD_SQL).exists().isRegularFile();
        String sql = Files.readString(FORWARD_SQL);
        assertThat(sql)
                .containsIgnoringCase("ALTER TABLE `biz_platform_feedback`")
                .containsIgnoringCase("ADD COLUMN `ai_sentiment` varchar(16) NULL DEFAULT NULL")
                .containsIgnoringCase("ADD COLUMN `ai_urgency` varchar(16) NULL DEFAULT NULL")
                .containsIgnoringCase("ADD COLUMN `ai_cluster_key` varchar(64) NULL DEFAULT NULL")
                .containsIgnoringCase("ADD COLUMN `ai_summary` varchar(200) NULL DEFAULT NULL")
                .containsIgnoringCase("ADD COLUMN `ai_triage_source` varchar(16) NULL DEFAULT NULL")
                .containsIgnoringCase("ADD COLUMN `ai_triaged_at` datetime NULL DEFAULT NULL")
                .containsIgnoringCase("ADD KEY `idx_fb_ai_cluster` (`ai_cluster_key`, `status`, `create_time`)")
                .doesNotContainIgnoringCase("DROP TABLE")
                .doesNotContainIgnoringCase("DROP COLUMN")
                .doesNotContainIgnoringCase("TRUNCATE");
    }

    @Test
    void rollbackMigrationDropsExactSixColumnsAndIndex() throws IOException {
        assertThat(ROLLBACK_SQL).exists().isRegularFile();
        String sql = Files.readString(ROLLBACK_SQL);
        assertThat(sql)
                .containsIgnoringCase("ALTER TABLE `biz_platform_feedback`")
                .containsIgnoringCase("DROP INDEX `idx_fb_ai_cluster`")
                .containsIgnoringCase("DROP COLUMN `ai_triaged_at`")
                .containsIgnoringCase("DROP COLUMN `ai_triage_source`")
                .containsIgnoringCase("DROP COLUMN `ai_summary`")
                .containsIgnoringCase("DROP COLUMN `ai_cluster_key`")
                .containsIgnoringCase("DROP COLUMN `ai_urgency`")
                .containsIgnoringCase("DROP COLUMN `ai_sentiment`");
    }

    @Test
    void entityMarksAllSixAiColumnsWithFieldStrategyNeverToPreventOverwriteByUpdateById() throws Exception {
        List<String> aiFields = List.of(
                "aiSentiment", "aiUrgency", "aiClusterKey", "aiSummary", "aiTriageSource", "aiTriagedAt");
        for (String name : aiFields) {
            Field field = BizPlatformFeedback.class.getDeclaredField(name);
            TableField tf = field.getAnnotation(TableField.class);
            assertThat(tf)
                    .as("Field %s must declare @TableField(updateStrategy = FieldStrategy.NEVER)", name)
                    .isNotNull();
            assertThat(tf.updateStrategy()).isEqualTo(FieldStrategy.NEVER);
        }
    }
}
