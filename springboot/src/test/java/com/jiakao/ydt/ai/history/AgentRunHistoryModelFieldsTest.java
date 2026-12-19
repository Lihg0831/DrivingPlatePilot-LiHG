package com.jiakao.ydt.ai.history;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelRunPin;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.dto.aihistory.AiAgentRunDetail;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * T1-4 acceptance tests for BizAiAgentRun model pinning columns, AiAgentRunService.start overload,
 * historical null-column compatibility, and non-ADMIN redaction of internal baseUrl/revisions
 * (SPEC-01 FR-01-05, FR-01-08, AC-01-05, AC-01-11).
 */
class AgentRunHistoryModelFieldsTest {

    private BizAiAgentRunMapper mapper;
    private AiAgentRunService service;

    @BeforeAll
    static void initMybatisLambdaCache() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), BizAiAgentRun.class);
    }

    @BeforeEach
    void setUp() {
        mapper = mock(BizAiAgentRunMapper.class);
        AiHistoryJsonCodec codec = new AiHistoryJsonCodec(new ObjectMapper());
        service = new AiAgentRunService(mapper, codec);
    }

    @Test
    void startWithModelPinPersistsAllSixAuditFieldsWithoutStoringApiKey() {
        SecurityUser admin = new SecurityUser(1L, "admin", "", "ADMIN", null, true);
        ResolvedAgentModelConfig resolved = new ResolvedAgentModelConfig(
                AgentModelScope.ADMIN,
                AgentModelProvider.OPENAI_COMPATIBLE,
                "https://api.deepseek.com/v1",
                "deepseek-chat",
                "sk-must-never-be-persisted",
                "a".repeat(64),
                "https://api.deepseek.com",
                4,
                2,
                1,
                AgentModelConfigSource.ROLE);
        AgentModelRunPin pin = AgentModelRunPin.from(resolved);

        ArgumentCaptor<BizAiAgentRun> captor = ArgumentCaptor.forClass(BizAiAgentRun.class);
        when(mapper.insert(captor.capture())).thenAnswer(invocation -> {
            BizAiAgentRun row = invocation.getArgument(0);
            row.setId(9001L);
            return 1;
        });

        long runId = service.start(
                admin,
                "ADMIN_GOVERNANCE",
                "平台运营总览",
                Map.of("analysisType", "PLATFORM_PULSE", "periodDays", 365),
                120_000L,
                60_000L,
                "admin_governance_graph",
                pin);

        assertThat(runId).isEqualTo(9001L);
        BizAiAgentRun persisted = captor.getValue();
        assertThat(persisted.getModelScopeCode()).isEqualTo("ADMIN");
        assertThat(persisted.getModelGlobalRevision()).isEqualTo(4);
        assertThat(persisted.getModelRoleRevision()).isEqualTo(2);
        assertThat(persisted.getModelName()).isEqualTo("deepseek-chat");
        assertThat(persisted.getModelBaseUrl()).isEqualTo("https://api.deepseek.com/v1");
        assertThat(persisted.getModelConfigSource()).isEqualTo("ROLE");
        assertThat(persisted.toString()).doesNotContain("sk-must-never-be-persisted");
    }

    @Test
    void detailExposesModelAuditToAdminOnlyAndHidesInternalUrlAndRevisionsFromNonAdmin() {
        BizAiAgentRun adminRow = sampleCompletedRow(101L, 1L, "ADMIN", "ADMIN_GOVERNANCE");
        adminRow.setModelScopeCode("ADMIN");
        adminRow.setModelGlobalRevision(3);
        adminRow.setModelRoleRevision(1);
        adminRow.setModelName("deepseek-chat");
        adminRow.setModelBaseUrl("https://api.deepseek.com/v1");
        adminRow.setModelConfigSource("ROLE");

        SecurityUser admin = new SecurityUser(1L, "admin", "", "ADMIN", null, true);
        when(mapper.selectOne(any())).thenReturn(adminRow);

        AiAgentRunDetail adminDetail = service.detail(admin, 101L);
        assertThat(adminDetail.modelName()).isEqualTo("deepseek-chat");
        assertThat(adminDetail.modelAudit()).isNotNull();
        assertThat(adminDetail.modelAudit().scopeCode()).isEqualTo("ADMIN");
        assertThat(adminDetail.modelAudit().globalRevision()).isEqualTo(3);
        assertThat(adminDetail.modelAudit().roleRevision()).isEqualTo(1);
        assertThat(adminDetail.modelAudit().baseUrl()).isEqualTo("https://api.deepseek.com/v1");
        assertThat(adminDetail.modelAudit().configSource()).isEqualTo("ROLE");

        // Non-ADMIN (STUDENT) must NOT receive internal baseUrl, source, or revision numbers
        BizAiAgentRun studentRow = sampleCompletedRow(102L, 501L, "STUDENT", "STUDENT_DRIVING");
        studentRow.setModelScopeCode("STUDENT");
        studentRow.setModelGlobalRevision(3);
        studentRow.setModelRoleRevision(5);
        studentRow.setModelName("deepseek-chat");
        studentRow.setModelBaseUrl("https://private-gateway.example.com/v1");
        studentRow.setModelConfigSource("ROLE");

        SecurityUser student = new SecurityUser(501L, "student_501", "", "STUDENT", 1L, true);
        when(mapper.selectOne(any())).thenReturn(studentRow);

        AiAgentRunDetail studentDetail = service.detail(student, 102L);
        assertThat(studentDetail.modelName()).isNull();
        assertThat(studentDetail.modelAudit()).isNull();
        assertThat(studentDetail.graphId()).isNull();
        assertThat(studentDetail.orchestration()).isNull();
        assertThat(studentDetail.trajectory()).isEmpty();
        assertThat(studentDetail.toolTrace()).isEmpty();
    }

    @Test
    void detailReadsLegacyHistoricalRowWithNullModelColumnsWithoutError() {
        BizAiAgentRun legacyRow = sampleCompletedRow(88L, 1L, "ADMIN", "ADMIN_GOVERNANCE");
        SecurityUser admin = new SecurityUser(1L, "admin", "", "ADMIN", null, true);
        when(mapper.selectOne(any())).thenReturn(legacyRow);

        AiAgentRunDetail detail = service.detail(admin, 88L);
        assertThat(detail.id()).isEqualTo(88L);
        assertThat(detail.modelName()).isNull();
        assertThat(detail.modelAudit()).isNull();
    }

    private static BizAiAgentRun sampleCompletedRow(Long id, Long userId, String roleCode, String agentType) {
        BizAiAgentRun row = new BizAiAgentRun();
        row.setId(id);
        row.setUserId(userId);
        row.setRoleCode(roleCode);
        row.setAgentType(agentType);
        row.setGraphId("admin_governance_graph");
        row.setTitle("测试任务");
        row.setRequestJson("{\"periodDays\":365}");
        row.setResultJson("{\"delivery\":\"报告正文\"}");
        row.setStatus("SUCCEEDED");
        row.setDegraded(false);
        row.setSummary("摘要");
        row.setStartedAt(LocalDateTime.now().minusSeconds(10));
        row.setCompletedAt(LocalDateTime.now());
        row.setDurationMs(10_000L);
        return row;
    }
}
