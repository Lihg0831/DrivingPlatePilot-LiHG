package com.jiakao.ydt.ai.history;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryRecord;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryRecorder;
import com.jiakao.ydt.agent.observability.AgentObservabilityService;
import com.jiakao.ydt.agent.observability.AgentRunMetrics;
import com.jiakao.ydt.dto.aihistory.AiAgentRunDetail;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SPEC-06 T6-5 (M3b): Behavior tests for {@link AgentRunCreationService},
 * {@link AgentRunQueryService}, {@link AgentRunLifecycleService},
 * {@link AgentRunTrajectoryWriter}, and {@link AiAgentRunService#detail}
 * {@code adminDiagnostics} wiring (non-null ONLY for ADMIN, null for STUDENT/COACH/SCHOOL).
 */
class AiAgentRunDecompositionTest {

    private BizAiAgentRunMapper mapper;
    private AiHistoryJsonCodec codec;
    private TrajectoryRecorder trajectoryRecorder;
    private AgentObservabilityService observabilityService;

    private AgentRunCreationService creationService;
    private AgentRunTrajectoryWriter trajectoryWriter;
    private AgentRunLifecycleService lifecycleService;
    private AgentRunQueryService queryService;
    private AiAgentRunService facade;

    @BeforeAll
    static void initMapping() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "ai-agent-run-decomp-test");
        assistant.setCurrentNamespace(AiAgentRunDecompositionTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, BizAiAgentRun.class);
    }

    @BeforeEach
    void setUp() {
        mapper = mock(BizAiAgentRunMapper.class);
        codec = new AiHistoryJsonCodec(new ObjectMapper().findAndRegisterModules());
        trajectoryRecorder = mock(TrajectoryRecorder.class);
        when(trajectoryRecorder.encode(any())).thenReturn("[]");
        observabilityService = new AgentObservabilityService(mapper, codec);

        creationService = new AgentRunCreationService(mapper, codec);
        trajectoryWriter = new AgentRunTrajectoryWriter(trajectoryRecorder);
        lifecycleService = new AgentRunLifecycleService(mapper, codec, trajectoryWriter);
        queryService = new AgentRunQueryService(mapper, codec, lifecycleService, observabilityService);
        facade = new AiAgentRunService(creationService, queryService, lifecycleService, trajectoryWriter);
    }

    @Test
    void detailPopulatesAdminDiagnosticsOnlyForAdminAndReturnsNullForAllNonAdminRoles() {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("admin_governance_graph", "ADMIN");
        recorder.useRunId(1001L);
        var span = recorder.beginSpan(AgentTrajectoryEvent.SPAN_FINAL_AUTHOR, "governance_author", "", "作者");
        recorder.endSpan(span, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "完成");
        String trajectoryJson = codec.writeTrajectory(recorder.persistedEvents());

        when(mapper.selectList(any())).thenReturn(List.of());
        when(mapper.update(any(), any(Wrapper.class))).thenReturn(1);

        // 1. ADMIN caller receives populated adminDiagnostics
        BizAiAgentRun adminRow = completedRow(1001L, 1L, "ADMIN", "ADMIN_GOVERNANCE", "admin_governance_graph");
        adminRow.setModelName("qwen-plus");
        adminRow.setModelScopeCode("ALL");
        adminRow.setModelConfigSource("GLOBAL");
        adminRow.setModelGlobalRevision(2);
        adminRow.setModelBaseUrl("https://dashscope.aliyuncs.com");
        adminRow.setLlmCalls(1);
        adminRow.setToolCalls(2);
        adminRow.setInputTokens(150L);
        adminRow.setOutputTokens(60L);
        adminRow.setUsageSource("PROVIDER");
        adminRow.setDegraded(true);
        adminRow.setDegradedReasonCode("PARTIAL_FACTS");
        adminRow.setTrajectoryJson(trajectoryJson);
        when(mapper.selectOne(any())).thenReturn(adminRow);

        SecurityUser admin = new SecurityUser(1L, "admin", "", "ADMIN", null, true);
        AiAgentRunDetail adminDetail = facade.detail(admin, 1001L);

        assertThat(adminDetail.adminDiagnostics()).isNotNull();
        assertThat(adminDetail.adminDiagnostics().runId()).isEqualTo(1001L);
        assertThat(adminDetail.adminDiagnostics().degradedReasonCode()).isEqualTo("PARTIAL_FACTS");
        assertThat(adminDetail.adminDiagnostics().degradedReasonLabel()).isEqualTo("部分事实缺失");
        assertThat(adminDetail.adminDiagnostics().model().modelName()).isEqualTo("qwen-plus");
        assertThat(adminDetail.adminDiagnostics().metrics().llmCalls()).isEqualTo(1);
        assertThat(adminDetail.adminDiagnostics().nodeFlow()).containsExactly("governance_author");
        assertThat(adminDetail.modelAudit()).isNotNull();

        // 2. Non-ADMIN callers (STUDENT, COACH, SCHOOL) MUST get adminDiagnostics == null and modelAudit == null
        List<String[]> nonAdmins = List.of(
                new String[]{"STUDENT", "STUDENT_DRIVING", "student_driving_graph"},
                new String[]{"COACH", "COACH_TEACHING", "coach_teaching_graph"},
                new String[]{"SCHOOL", "SCHOOL_OPERATION", "school_operation_graph"});
        for (String[] entry : nonAdmins) {
            String role = entry[0];
            String agentType = entry[1];
            String graphId = entry[2];
            BizAiAgentRun row = completedRow(2001L, 77L, role, agentType, graphId);
            row.setModelName("qwen-plus");
            row.setModelScopeCode(role);
            row.setModelConfigSource("ROLE");
            row.setModelGlobalRevision(2);
            row.setModelRoleRevision(1);
            row.setModelBaseUrl("https://internal-secret.local/v1");
            row.setLlmCalls(3);
            row.setInputTokens(300L);
            row.setToolTraceJson("[{\"tool\":\"MOCK_EXAM_STATS\",\"status\":\"SUCCEEDED\",\"error\":null}]");
            row.setResultJson("{\"delivery\":\"# 正文\",\"orchestration\":{\"graphId\":\"" + graphId
                    + "\",\"roleCode\":\"" + role + "\",\"turns\":2,\"llmCallCount\":3,\"promptTokens\":100,"
                    + "\"completionTokens\":50,\"totalTokens\":150,\"finalAuthor\":\"author\","
                    + "\"guardrailTripped\":\"\",\"degraded\":false,\"degradedReason\":\"\"},"
                    + "\"toolTrace\":[{\"tool\":\"MOCK_EXAM_STATS\"}],\"trajectory\":[{\"event\":\"route\"}]}");
            row.setTrajectoryJson(trajectoryJson);
            when(mapper.selectOne(any())).thenReturn(row);

            SecurityUser caller = new SecurityUser(77L, role.toLowerCase(), "", role, 11L, true);
            AiAgentRunDetail detail = facade.detail(caller, 2001L);

            assertThat(detail.adminDiagnostics())
                    .as("非管理员角色 %s 的 adminDiagnostics 必须为 null", role)
                    .isNull();
            assertThat(detail.modelAudit())
                    .as("非管理员角色 %s 的 modelAudit 必须为 null", role)
                    .isNull();
            assertThat(detail.graphId())
                    .as("非管理员角色 %s 的 graphId 必须为 null", role)
                    .isNull();
            assertThat(detail.orchestration())
                    .as("非管理员角色 %s 的 orchestration 必须为 null", role)
                    .isNull();
            assertThat(detail.trajectory())
                    .as("非管理员角色 %s 的 trajectory 必须为空", role)
                    .isEmpty();
            assertThat(detail.toolTrace())
                    .as("非管理员角色 %s 的 toolTrace 必须为空", role)
                    .isEmpty();
            assertThat(detail.modelName())
                    .as("非管理员角色 %s 的 modelName 必须为 null", role)
                    .isNull();
            assertThat(detail.result().has("orchestration"))
                    .as("非管理员角色 %s 的 result JSON 不得透出 orchestration", role)
                    .isFalse();
            assertThat(detail.result().has("trajectory"))
                    .as("非管理员角色 %s 的 result JSON 不得透出 trajectory", role)
                    .isFalse();
            assertThat(detail.result().has("toolTrace"))
                    .as("非管理员角色 %s 的 result JSON 不得透出 toolTrace", role)
                    .isFalse();
            assertThat(detail.delivery()).isEqualTo("# 正文");
        }
    }

    @Test
    void trajectoryWriterDefersMirrorUntilTransactionCommitsWhenSynchronizationActive() {
        BizAiAgentRun running = completedRow(501L, 7L, "STUDENT", "STUDENT_DRIVING", "student_driving_graph");
        running.setStatus("RUNNING");
        BizAiAgentRun patch = new BizAiAgentRun();
        patch.setStatus("SUCCEEDED");
        patch.setDegraded(false);

        TrajectoryRecord record = trajectoryWriter.applyGraphFields(
                patch, 501L, running, "student_driving_graph", List.of());
        assertThat(record).isNotNull();

        TransactionSynchronizationManager.initSynchronization();
        try {
            trajectoryWriter.mirrorAfterCommit(record);
            // Not yet committed -> mirror must NOT have been invoked yet
            verify(trajectoryRecorder, never()).mirror(any());

            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            verify(trajectoryRecorder).mirror(record);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void pendingMetricsAndQueuedAtThreadLocalsCleanUpAndDelegateThroughFacade() {
        when(mapper.insert(any())).thenAnswer(inv -> {
            BizAiAgentRun row = inv.getArgument(0);
            row.setId(999L);
            return 1;
        });

        LocalDateTime queuedAt = LocalDateTime.of(2026, 12, 14, 10, 0, 0);
        SecurityUser student = new SecurityUser(7L, "stu", "", "STUDENT", null, true);

        long runId = AiAgentRunService.withPendingQueuedAt(queuedAt, () ->
                facade.start(student, "STUDENT_DRIVING", "练习", Map.of("subject", 1),
                        30_000L, 60_000L, "student_driving_graph", null));
        assertThat(runId).isEqualTo(999L);
        assertThat(AgentRunCreationService.consumePendingQueuedAt()).isNull();

        AgentRunMetrics metrics = new AgentRunMetrics(queuedAt, 10L, 100L, 1, 2, 50L, 20L, null, "PROVIDER", null);
        AiAgentRunService.withPendingMetrics(metrics, () -> {
            assertThat(AiAgentRunService.currentPendingMetrics()).isSameAs(metrics);
        });
        assertThat(AiAgentRunService.currentPendingMetrics()).isNull();
    }

    @Test
    void withPendingQueuedAtPreservesQueuedAtAcrossFiveSixAndSevenArgStartOverloads() {
        org.mockito.ArgumentCaptor<BizAiAgentRun> inserted = org.mockito.ArgumentCaptor.forClass(BizAiAgentRun.class);
        when(mapper.insert(inserted.capture())).thenAnswer(inv -> {
            BizAiAgentRun row = inv.getArgument(0);
            row.setId(1000L);
            return 1;
        });

        LocalDateTime queuedAt = LocalDateTime.of(2026, 12, 14, 11, 30, 0);
        SecurityUser student = new SecurityUser(7L, "stu", "", "STUDENT", null, true);

        AiAgentRunService.withPendingQueuedAt(queuedAt, () ->
                facade.start(student, "STUDENT_DRIVING", "5参", Map.of("subject", 1), 30_000L));
        AiAgentRunService.withPendingQueuedAt(queuedAt, () ->
                facade.start(student, "STUDENT_DRIVING", "6参", Map.of("subject", 1), 30_000L, 60_000L));
        AiAgentRunService.withPendingQueuedAt(queuedAt, () ->
                facade.start(student, "STUDENT_DRIVING", "7参", Map.of("subject", 1),
                        30_000L, 60_000L, "student_driving_graph"));

        AiAgentRunService.withPendingQueuedAt(queuedAt, () ->
                creationService.start(student, "STUDENT_DRIVING", "direct-5", Map.of("subject", 1), 30_000L));
        AiAgentRunService.withPendingQueuedAt(queuedAt, () ->
                creationService.start(student, "STUDENT_DRIVING", "direct-6", Map.of("subject", 1), 30_000L, 60_000L));
        AiAgentRunService.withPendingQueuedAt(queuedAt, () ->
                creationService.start(student, "STUDENT_DRIVING", "direct-7", Map.of("subject", 1),
                        30_000L, 60_000L, "student_driving_graph"));

        assertThat(inserted.getAllValues()).hasSize(6)
                .allSatisfy(row -> assertThat(row.getQueuedAt()).isEqualTo(queuedAt));
        assertThat(AgentRunCreationService.consumePendingQueuedAt()).isNull();
    }

    private static BizAiAgentRun completedRow(
            Long id, Long userId, String roleCode, String agentType, String graphId) {
        BizAiAgentRun row = new BizAiAgentRun();
        row.setId(id);
        row.setUserId(userId);
        row.setRoleCode(roleCode);
        row.setAgentType(agentType);
        row.setGraphId(graphId);
        row.setTitle("测试运行");
        row.setRequestJson("{\"periodDays\":30}");
        row.setResultJson("{\"delivery\":\"# 正文\"}");
        row.setToolTraceJson("[]");
        row.setStatus("SUCCEEDED");
        row.setDegraded(false);
        row.setStartedAt(LocalDateTime.now().minusSeconds(3));
        row.setCompletedAt(LocalDateTime.now());
        row.setDurationMs(3_000L);
        return row;
    }
}
