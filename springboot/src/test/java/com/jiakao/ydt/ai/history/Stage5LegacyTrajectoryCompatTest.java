package com.jiakao.ydt.ai.history;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.model.DrivingAgentResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.dto.aihistory.AiAgentRunDetail;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * SPEC-05 T5-4 / AC-05-04:
 * Verifies backward compatibility with SAA 1.1.0.0-RC2 (22/23/24-field) trajectory payloads,
 * pre-Stage-3 / pre-Stage-4 {@code result_json} without {@code dashboard} or {@code orchestration},
 * and forward-compatible unknown-field tolerance under Spring Boot 3.5.x / Jackson.
 */
class Stage5LegacyTrajectoryCompatTest {

    private BizAiAgentRunMapper mapper;
    private AiHistoryJsonCodec codec;
    private AiAgentRunService service;

    @BeforeAll
    static void initializeMapping() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "stage5-legacy-compat-test");
        assistant.setCurrentNamespace(Stage5LegacyTrajectoryCompatTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, BizAiAgentRun.class);
    }

    @BeforeEach
    void setUp() {
        mapper = mock(BizAiAgentRunMapper.class);
        ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        codec = new AiHistoryJsonCodec(objectMapper);
        service = new AiAgentRunService(mapper, codec);
    }

    @Test
    void rc2TwentyFourFieldTrajectoryAndPreStage4ResultDeserializeViaRunDetail() {
        BizAiAgentRun rc2Row = baseCompletedRow();
        rc2Row.setGraphId("student_driving_graph");
        // Pre-Stage-4 result_json: has delivery and orchestration, lacks Stage-4 dashboard
        rc2Row.setResultJson("""
                {
                  "advice": "重点巩固交通标志错题",
                  "delivery": "# 科目一复习计划\\n先刷交通标志错题。",
                  "degraded": false,
                  "orchestration": {
                    "graphId": "student_driving_graph",
                    "roleCode": "STUDENT",
                    "turns": 2,
                    "llmCallCount": 3,
                    "promptTokens": 120,
                    "completionTokens": 45,
                    "totalTokens": 165,
                    "finalAuthor": "study_plan_author",
                    "guardrailTripped": "",
                    "degraded": false,
                    "degradedReason": "",
                    "futureOrchestrationField": "ignored"
                  }
                }
                """);
        // Real 1.1.0.0-RC2 24-field trajectory events (pre-Stage-3 span columns/fields absent)
        rc2Row.setTrajectoryJson("""
                [
                  {
                    "seq": 0,
                    "event": "route",
                    "runId": 501,
                    "graphId": "student_driving_graph",
                    "role": "STUDENT",
                    "agent": "supervisor",
                    "model": "qwen-plus",
                    "turn": 1,
                    "llmCallIndex": 0,
                    "systemPromptHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                    "decision": "fact_expert",
                    "inputChars": 128,
                    "inputHash": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                    "outputChars": 24,
                    "outputHash": "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc",
                    "promptTokens": 80,
                    "completionTokens": 12,
                    "totalTokens": 92,
                    "usageSource": "provider",
                    "outputKey": "",
                    "durationMs": 145,
                    "summary": "派发 fact_expert",
                    "toolCalls": [],
                    "degraded": false
                  },
                  {
                    "seq": 1,
                    "event": "tool",
                    "runId": 501,
                    "graphId": "student_driving_graph",
                    "role": "STUDENT",
                    "agent": "MOCK_EXAM_STATS",
                    "model": null,
                    "turn": 1,
                    "llmCallIndex": 0,
                    "systemPromptHash": "",
                    "decision": "",
                    "inputChars": 15,
                    "inputHash": "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd",
                    "outputChars": 64,
                    "outputHash": "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee",
                    "promptTokens": 0,
                    "completionTokens": 0,
                    "totalTokens": 0,
                    "usageSource": "",
                    "outputKey": "student_fact_digest",
                    "durationMs": 18,
                    "summary": "MOCK_EXAM_STATS 成功",
                    "toolCalls": [
                      {
                        "name": "MOCK_EXAM_STATS",
                        "argsHash": "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff",
                        "ok": true,
                        "resultChars": 64
                      }
                    ],
                    "degraded": false
                  },
                  {
                    "seq": 2,
                    "event": "finalize",
                    "runId": 501,
                    "graphId": "student_driving_graph",
                    "role": "STUDENT",
                    "agent": "study_plan_author",
                    "model": "qwen-plus",
                    "turn": 2,
                    "llmCallIndex": 1,
                    "systemPromptHash": "",
                    "decision": "",
                    "inputChars": 90,
                    "inputHash": "1111111111111111111111111111111111111111111111111111111111111111",
                    "outputChars": 38,
                    "outputHash": "2222222222222222222222222222222222222222222222222222222222222222",
                    "promptTokens": 40,
                    "completionTokens": 33,
                    "totalTokens": 73,
                    "usageSource": "estimate",
                    "outputKey": "student_study_plan",
                    "durationMs": 210,
                    "summary": "# 科目一复习计划",
                    "toolCalls": [],
                    "degraded": false
                  }
                ]
                """);
        when(mapper.selectList(any())).thenReturn(List.of());
        when(mapper.selectOne(any())).thenReturn(rc2Row);

        AiAgentRunDetail studentDetail = service.detail(new SecurityUser(7L, "student", "", "STUDENT", null, true), 501L);

        assertThat(studentDetail.graphId()).isNull();
        assertThat(studentDetail.delivery()).isEqualTo("# 科目一复习计划\n先刷交通标志错题。");
        assertThat(studentDetail.result().path("dashboard").isMissingNode()).isTrue();
        assertThat(studentDetail.orchestration()).isNull();
        assertThat(studentDetail.modelName()).isNull();
        assertThat(studentDetail.modelAudit()).isNull();
        assertThat(studentDetail.trajectory()).isEmpty();

        // ADMIN retains full RC2 24-field legacy trajectory and orchestration compatibility decoding
        BizAiAgentRun adminRc2Row = baseCompletedRow();
        adminRc2Row.setId(502L);
        adminRc2Row.setUserId(1L);
        adminRc2Row.setRoleCode("ADMIN");
        adminRc2Row.setAgentType("ADMIN_GOVERNANCE");
        adminRc2Row.setGraphId("student_driving_graph");
        adminRc2Row.setResultJson(rc2Row.getResultJson());
        adminRc2Row.setTrajectoryJson(rc2Row.getTrajectoryJson());
        when(mapper.selectOne(any())).thenReturn(adminRc2Row);

        AiAgentRunDetail detail = service.detail(new SecurityUser(1L, "admin", "", "ADMIN", null, true), 502L);

        assertThat(detail.graphId()).isEqualTo("student_driving_graph");
        assertThat(detail.delivery()).isEqualTo("# 科目一复习计划\n先刷交通标志错题。");
        assertThat(detail.result().path("dashboard").isMissingNode()).isTrue();
        assertThat(detail.orchestration()).isNotNull();
        assertThat(detail.orchestration().finalAuthor()).isEqualTo("study_plan_author");
        assertThat(detail.orchestration().totalTokens()).isEqualTo(165L);
        assertThat(detail.modelName()).isNull();
        assertThat(detail.modelAudit()).isNull();

        assertThat(detail.trajectory()).hasSize(3);
        AgentTrajectoryEvent route = detail.trajectory().get(0);
        assertThat(route.runId()).isEqualTo(501L);
        assertThat(route.usageSource()).isEqualTo("provider");
        assertThat(route.spanType()).isEmpty();
        assertThat(route.spanId()).isEmpty();
        assertThat(route.parentSpanId()).isEmpty();
        assertThat(route.status()).isEmpty();
        assertThat(route.errorCategory()).isEmpty();
        assertThat(route.startedAtMs()).isNull();
        assertThat(route.cachedTokens()).isNull();

        AgentTrajectoryEvent tool = detail.trajectory().get(1);
        assertThat(tool.toolCalls()).hasSize(1);
        assertThat(tool.toolCalls().get(0).name()).isEqualTo("MOCK_EXAM_STATS");
        assertThat(tool.toolCalls().get(0).ok()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
            "22, false, false",
            "23, false, true",
            "24, true,  true"
    })
    void trajectoryVariantsWith22To24FieldsAndUnknownFieldsDeserializeCleanly(
            int fieldVariant, boolean includeRunId, boolean includeDegraded) {
        StringBuilder json = new StringBuilder("{")
                .append("\"seq\":0,")
                .append("\"event\":\"model\",");
        if (includeRunId) {
            json.append("\"runId\":501,");
        }
        json.append("\"graphId\":\"coach_teaching_graph\",")
                .append("\"role\":\"COACH\",")
                .append("\"agent\":\"fact_expert\",")
                .append("\"model\":\"qwen-plus\",")
                .append("\"turn\":1,")
                .append("\"llmCallIndex\":0,")
                .append("\"systemPromptHash\":\"\",")
                .append("\"decision\":\"\",")
                .append("\"inputChars\":12,")
                .append("\"inputHash\":\"abc\",")
                .append("\"outputChars\":20,")
                .append("\"outputHash\":\"def\",")
                .append("\"promptTokens\":10,")
                .append("\"completionTokens\":5,")
                .append("\"totalTokens\":15,")
                .append("\"usageSource\":\"provider\",")
                .append("\"outputKey\":\"coach_fact_digest\",")
                .append("\"durationMs\":33,")
                .append("\"summary\":\"事实摘要\",")
                .append("\"toolCalls\":[{\"name\":\"COACH_FACTS\",\"argsHash\":\"h1\",\"ok\":true,\"resultChars\":50,\"futureNested\":123}],");
        if (includeDegraded) {
            json.append("\"degraded\":false,");
        }
        json.append("\"futureMetric\":42,")
                .append("\"futureTag\":\"saa-1.1.2-compat\"")
                .append("}");

        JsonNode node = codec.readTree(json.toString(), "Agent 历史记录");
        AgentTrajectoryEvent event = codec.readObject(node, AgentTrajectoryEvent.class, "Agent 历史记录");

        assertThat(event.seq()).isZero();
        assertThat(event.event()).isEqualTo("model");
        assertThat(event.runId()).isEqualTo(includeRunId ? 501L : 0L);
        assertThat(event.degraded()).isFalse();
        assertThat(event.toolCalls()).hasSize(1);
        assertThat(event.toolCalls().get(0).name()).isEqualTo("COACH_FACTS");
        assertThat(event.spanType()).isEmpty();
        assertThat(event.startedAtMs()).isNull();
        assertThat(event.cachedTokens()).isNull();
    }

    @Test
    void preStage3LegacyResultWithoutOrchestrationOrDashboardReadsCleanly() {
        BizAiAgentRun legacy = baseCompletedRow();
        legacy.setResultJson("""
                {
                  "advice": "历史同步分析建议",
                  "degraded": false,
                  "legacyExtraField": "retained-safely"
                }
                """);
        legacy.setTrajectoryJson(null);
        legacy.setGraphId(null);
        when(mapper.selectList(any())).thenReturn(List.of());
        when(mapper.selectOne(any())).thenReturn(legacy);

        AiAgentRunDetail detail = service.detail(new SecurityUser(7L, "student", "", "STUDENT", null, true), 501L);

        assertThat(detail.graphId()).isNull();
        assertThat(detail.orchestration()).isNull();
        assertThat(detail.delivery()).isEmpty();
        assertThat(detail.trajectory()).isEmpty();
        assertThat(detail.result().path("advice").asText()).isEqualTo("历史同步分析建议");
        assertThat(detail.result().path("dashboard").isMissingNode()).isTrue();
    }

    @Test
    void dualLayerResponsesIgnoreUnknownFieldsAndSupportOptionalDashboardViaCodec() {
        String studentWithUnknownAndDashboard = """
                {
                  "runId": 501,
                  "subject": 1,
                  "advice": "优先复习交通标志",
                  "delivery": "## 每日训练\\n先练交通标志",
                  "degraded": false,
                  "unknownFutureField": "v2",
                  "dashboard": {
                    "schemaVersion": "v1",
                    "statusBadge": {"level": "GOOD", "label": "状态良好", "headline": "保持节奏"},
                    "metricCards": [],
                    "chartSeries": [],
                    "highlights": [],
                    "plainActions": ["每天练习1套模拟题"],
                    "futureDashboardHint": true
                  }
                }
                """;
        DrivingAgentResponse student = codec.readObject(
                codec.readTree(studentWithUnknownAndDashboard, "结果"),
                DrivingAgentResponse.class,
                "结果");
        assertThat(student.getDashboard()).isNotNull();
        assertThat(student.getDashboard().statusBadge().level()).isEqualTo(BusinessDashboardView.LEVEL_GOOD);

        String roleWithoutDashboard = """
                {
                  "runId": 502,
                  "agentType": "COACH_TEACHING",
                  "analysisType": "TEACHING_PLAN",
                  "resultState": "ANALYZED",
                  "degraded": false,
                  "scopeLabel": "本人名下学员",
                  "summary": "教学计划已生成",
                  "unknownRoleExtra": 99
                }
                """;
        RoleAgentAnalysisResponse role = codec.readObject(
                codec.readTree(roleWithoutDashboard, "结果"),
                RoleAgentAnalysisResponse.class,
                "结果");
        assertThat(role.runId()).isEqualTo(502L);
        assertThat(role.dashboard()).isNull();
        assertThat(role.orchestration()).isNull();
    }

    private static BizAiAgentRun baseCompletedRow() {
        BizAiAgentRun row = new BizAiAgentRun();
        row.setId(501L);
        row.setUserId(7L);
        row.setRoleCode("STUDENT");
        row.setAgentType("STUDENT_DRIVING");
        row.setTitle("科目一练习建议");
        row.setRequestJson("{\"subject\":1,\"windowDays\":30}");
        row.setToolTraceJson("[]");
        row.setStatus("SUCCEEDED");
        row.setDegraded(false);
        row.setStartedAt(LocalDateTime.of(2026, 12, 1, 9, 0, 0));
        row.setCompletedAt(LocalDateTime.of(2026, 12, 1, 9, 0, 5));
        row.setDurationMs(5_000L);
        return row;
    }
}
