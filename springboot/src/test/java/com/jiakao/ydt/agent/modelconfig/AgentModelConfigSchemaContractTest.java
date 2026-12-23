package com.jiakao.ydt.agent.modelconfig;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.jiakao.ydt.entity.SysAgentModelConfig;
import com.jiakao.ydt.mapper.SysAgentModelConfigMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T1-1 acceptance contract test (SPEC-01 §9 / FR-01-01, FR-01-02, FR-01-04, FR-01-08, NFR-01-07, AC-01-11).
 */
class AgentModelConfigSchemaContractTest {

    private static final Path FORWARD_MIGRATION = Path.of(
            "..", "database", "migrations", "V20261124__agent_model_config.sql");
    private static final Path ROLLBACK_MIGRATION = Path.of(
            "..", "database", "migrations", "R20261124__agent_model_config.sql");

    @Test
    void forwardMigrationCreatesModelConfigTableAndAdditiveRunColumns() throws IOException {
        assertThat(FORWARD_MIGRATION).exists();
        String migration = Files.readString(FORWARD_MIGRATION);

        assertThat(migration)
                .contains("CREATE TABLE IF NOT EXISTS `sys_agent_model_config`")
                .contains("`scope_code` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL")
                .contains("`revision` int UNSIGNED NOT NULL")
                .contains("`provider_type` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NULL")
                .contains("`base_url` varchar(512) NULL")
                .contains("`model_name` varchar(128) NULL")
                .contains("`api_key_ciphertext` text NULL")
                .contains("`api_key_nonce` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NULL")
                .contains("`api_key_fingerprint` char(64) CHARACTER SET ascii COLLATE ascii_bin NULL")
                .contains("`api_key_bound_origin` varchar(255) CHARACTER SET ascii COLLATE ascii_bin NULL")
                .contains("`key_version` smallint UNSIGNED NOT NULL DEFAULT 1")
                .contains("`use_config` tinyint(1) NOT NULL DEFAULT 1")
                .contains("`change_note` varchar(255) NULL")
                .contains("`created_by` bigint UNSIGNED NOT NULL")
                .contains("`create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)")
                .contains("UNIQUE KEY `uk_agent_model_scope_revision` (`scope_code`, `revision`)")
                .contains("KEY `idx_agent_model_scope_latest` (`scope_code`, `revision` DESC)");

        assertThat(migration)
                .contains("ALTER TABLE `biz_ai_agent_run`")
                .contains("ADD COLUMN `model_scope_code` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NULL")
                .contains("ADD COLUMN `model_global_revision` int UNSIGNED NULL")
                .contains("ADD COLUMN `model_role_revision` int UNSIGNED NULL")
                .contains("ADD COLUMN `model_name` varchar(128) NULL")
                .contains("ADD COLUMN `model_base_url` varchar(512) NULL")
                .contains("ADD COLUMN `model_config_source` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NULL");

        assertThat(migration)
                .as("Forward migration must be additive-only and never add any API key column to biz_ai_agent_run")
                .doesNotContain("DROP TABLE")
                .doesNotContain("DROP COLUMN");
        String runAlterBlock = migration.substring(migration.indexOf("ALTER TABLE `biz_ai_agent_run`"));
        assertThat(runAlterBlock).doesNotContainIgnoringCase("api_key");
    }

    @Test
    void rollbackMigrationDropsOnlyAddedColumnsAndConfigTable() throws IOException {
        assertThat(ROLLBACK_MIGRATION).exists();
        String rollback = Files.readString(ROLLBACK_MIGRATION).replace("\r\n", "\n");
        String statements = rollback.lines()
                .map(String::strip)
                .filter(line -> !line.isEmpty() && !line.startsWith("--"))
                .collect(Collectors.joining("\n"));

        assertThat(statements)
                .contains("ALTER TABLE `biz_ai_agent_run`")
                .contains("DROP COLUMN `model_config_source`")
                .contains("DROP COLUMN `model_base_url`")
                .contains("DROP COLUMN `model_name`")
                .contains("DROP COLUMN `model_role_revision`")
                .contains("DROP COLUMN `model_global_revision`")
                .contains("DROP COLUMN `model_scope_code`")
                .contains("DROP TABLE IF EXISTS `sys_agent_model_config`;");

        assertThat(statements)
                .as("Rollback must never touch biz_ai_agent_run table or legacy columns")
                .doesNotContain("DROP TABLE IF EXISTS `biz_ai_agent_run`")
                .doesNotContain("tool_trace_json")
                .doesNotContain("trajectory_json");
    }

    @Test
    void entityResolvesToSysAgentModelConfigAndRedactsSecretsInToString() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "agent-model-config-contract");
        assistant.setCurrentNamespace(AgentModelConfigSchemaContractTest.class.getName());

        TableInfo tableInfo = TableInfoHelper.initTableInfo(assistant, SysAgentModelConfig.class);
        assertThat(tableInfo.getTableName()).isEqualTo("sys_agent_model_config");
        assertThat(tableInfo.getIdType().name()).isEqualTo("AUTO");
        assertThat(tableInfo.getKeyProperty()).isEqualTo("id");
        assertThat(tableInfo.getKeyColumn()).isEqualTo("id");

        Map<String, Class<?>> actualFields = Arrays.stream(SysAgentModelConfig.class.getDeclaredFields())
                .filter(field -> !field.isSynthetic())
                .collect(Collectors.toMap(
                        field -> field.getName(),
                        field -> field.getType(),
                        (left, right) -> left,
                        LinkedHashMap::new));

        assertThat(actualFields).containsExactlyInAnyOrderEntriesOf(Map.ofEntries(
                Map.entry("id", Long.class),
                Map.entry("scopeCode", String.class),
                Map.entry("revision", Integer.class),
                Map.entry("providerType", String.class),
                Map.entry("baseUrl", String.class),
                Map.entry("modelName", String.class),
                Map.entry("apiKeyCiphertext", String.class),
                Map.entry("apiKeyNonce", String.class),
                Map.entry("apiKeyFingerprint", String.class),
                Map.entry("apiKeyBoundOrigin", String.class),
                Map.entry("keyVersion", Integer.class),
                Map.entry("useConfig", Boolean.class),
                Map.entry("changeNote", String.class),
                Map.entry("createdBy", Long.class),
                Map.entry("createTime", LocalDateTime.class)));

        SysAgentModelConfig sample = new SysAgentModelConfig();
        sample.setScopeCode("GLOBAL");
        sample.setRevision(1);
        sample.setApiKeyCiphertext("SENSITIVE_CIPHERTEXT_SAMPLE");
        sample.setApiKeyNonce("SENSITIVE_NONCE_SAMPLE");
        sample.setApiKeyFingerprint("SENSITIVE_FINGERPRINT_SAMPLE");
        String rendered = sample.toString();
        assertThat(rendered)
                .doesNotContain("SENSITIVE_CIPHERTEXT_SAMPLE")
                .doesNotContain("SENSITIVE_NONCE_SAMPLE")
                .doesNotContain("SENSITIVE_FINGERPRINT_SAMPLE");
    }

    @Test
    void enumsDefineExactScopesProvidersAndSources() {
        assertThat(AgentModelScope.values()).containsExactly(
                AgentModelScope.GLOBAL,
                AgentModelScope.STUDENT,
                AgentModelScope.COACH,
                AgentModelScope.SCHOOL,
                AgentModelScope.ADMIN,
                AgentModelScope.HOME_CHAT,
                AgentModelScope.RAG_EMBEDDING);
        assertThat(AgentModelScope.HOME_CHAT.name().length()).isLessThanOrEqualTo(16);
        assertThat(AgentModelScope.RAG_EMBEDDING.name().length()).isLessThanOrEqualTo(16);
        assertThat(AgentModelProvider.values()).containsExactly(
                AgentModelProvider.OPENAI_COMPATIBLE,
                AgentModelProvider.DASHSCOPE_NATIVE);
        assertThat(AgentModelConfigSource.values()).containsExactly(
                AgentModelConfigSource.ENV,
                AgentModelConfigSource.GLOBAL,
                AgentModelConfigSource.ROLE,
                AgentModelConfigSource.HOME_CHAT,
                AgentModelConfigSource.RAG_EMBEDDING);
    }

    @Test
    void mapperExtendsBaseMapperAndDeclaresRevisionQueries() {
        assertThat(SysAgentModelConfigMapper.class.isInterface()).isTrue();
        assertThat(SysAgentModelConfigMapper.class.isAnnotationPresent(Mapper.class)).isTrue();
        assertThat(BaseMapper.class.isAssignableFrom(SysAgentModelConfigMapper.class)).isTrue();

        var methodNames = Arrays.stream(SysAgentModelConfigMapper.class.getDeclaredMethods())
                .map(Method::getName)
                .collect(Collectors.toSet());
        assertThat(methodNames).contains(
                "selectLatestByScope",
                "selectByScopeAndRevision",
                "selectRevisionsByScope",
                "countByScope");
    }
}
