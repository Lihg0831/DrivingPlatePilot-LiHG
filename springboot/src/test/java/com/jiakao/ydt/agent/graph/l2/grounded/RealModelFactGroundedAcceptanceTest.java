package com.jiakao.ydt.agent.graph.l2.grounded;

import com.alibaba.cloud.ai.dashscope.api.DashScopeApi;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.coach.CoachStudentDetailCollector;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardAssembler;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.l2.ConditionalKnowledgeSearchNode;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactCollector;
import com.jiakao.ydt.agent.graph.l2.L2GraphExecutionPipeline;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorRenderer;
import com.jiakao.ydt.agent.graph.l2.ToolResultProjector;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.model.StudentPreferences;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.scope.AgentScopeResolver;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityCollector;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.StudentProgressContextTool;
import com.jiakao.ydt.agent.tool.StudentQuestionActionTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.io.ClassPathResource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 真实 DashScope 大模型在线四角色 Fact-Grounded 冒烟验收门禁（AC-FG-07）。
 *
 * <p>默认离线 {@code mvn test} 跳过；仅在设置 {@code RUN_REAL_MODEL_TESTS=true} 且提供
 * {@code DASHSCOPE_API_KEY} 环境变量时执行，校验四角色 4/4 零降级直出。</p>
 */
@EnabledIfEnvironmentVariable(named = "RUN_REAL_MODEL_TESTS", matches = "true")
class RealModelFactGroundedAcceptanceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 25);
    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 25, 19, 43);

    @Test
    void allFourRolesCompleteWithoutDegradationAgainstRealDashScopeModel() {
        String apiKey = System.getenv("DASHSCOPE_API_KEY");
        assumeTrue(apiKey != null && !apiKey.isBlank(), "DASHSCOPE_API_KEY 未设置，跳过真实模型冒烟");

        String modelName = System.getenv("DASHSCOPE_MODEL");
        if (modelName == null || modelName.isBlank()) {
            modelName = "qwen-plus";
        }

        DashScopeApi api = DashScopeApi.builder().apiKey(apiKey).build();
        DashScopeChatModel realModel = DashScopeChatModel.builder()
                .dashScopeApi(api)
                .defaultOptions(DashScopeChatOptions.builder().withModel(modelName).build())
                .build();
        TracedChatModel traced = new TracedChatModel(
                realModel, modelName, AgentModelProvider.DASHSCOPE_NATIVE, "https://dashscope.aliyuncs.com", null);

        AgentGraphExecutionService service = buildRealModelService(traced);

        // 1. ADMIN PLATFORM_PULSE (screenshot data shape)
        AgentGraphExecutionService.Execution adminExec = service.executeSync(
                new SecurityUser(1L, "admin", "", "ADMIN", null, true),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "", 90));
        assertThat(adminExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(adminExec.degraded()).isFalse();
        assertThat(adminExec.roleResponse().delivery()).contains("## 治理结论", "## 风险分级", "[依据：", "80", "198");

        // 2. STUDENT v2
        AgentGraphExecutionService.Execution studentExec = service.executeSync(
                new SecurityUser(20L, "student", "", "STUDENT", 1L, true),
                new AgentGraphRequest("student_driving_graph", "STUDENT_DRIVING", "STUDY_PLAN", "10天冲刺科目一", 30, 1, 3, null,
                        new StudentPreferences(TODAY.plusDays(10), 45, "STEADY", List.of("WEAK_CHAPTERS"), "DETAILED")));
        assertThat(studentExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(studentExec.degraded()).isFalse();
        assertThat(studentExec.studentResponse().getDelivery()).contains("## 学情诊断与现状定位", "## 分阶段量化备考排期", "[依据：");

        // 3. COACH v2
        AgentGraphExecutionService.Execution coachExec = service.executeSync(
                new SecurityUser(10L, "coach", "", "COACH", 1L, true),
                AgentGraphRequest.forRole("coach_teaching_graph", "COACH_TEACHING", "STUDENT_RISK_REVIEW", "", 30));
        assertThat(coachExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(coachExec.degraded()).isFalse();
        assertThat(coachExec.roleResponse().delivery()).contains("## 名下学员整体画像", "学员林明", "[依据：");

        // 4. SCHOOL v2
        AgentGraphExecutionService.Execution schoolExec = service.executeSync(
                new SecurityUser(30L, "school", "", "SCHOOL", 1L, true),
                AgentGraphRequest.forRole("school_operation_graph", "SCHOOL_OPERATION", "OPERATIONS_PULSE", "", 365));
        assertThat(schoolExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(schoolExec.degraded()).isFalse();
        assertThat(schoolExec.roleResponse().delivery()).contains("## 本校运营与教学总览", "教练王强", "[依据：");
    }

    private AgentGraphExecutionService buildRealModelService(TracedChatModel traced) {
        AiAgentProperties properties = new AiAgentProperties();
        properties.setEnabled(true);
        properties.getRoleAgents().setEnabled(true);
        properties.getRoleAgents().setCoachEnabled(true);
        properties.getRoleAgents().setSchoolEnabled(true);
        properties.getRoleAgents().setAdminEnabled(true);
        properties.getGraph().setDeterministicFactsEnabled(true);
        properties.getGraph().setStructuredAuthorEnabled(true);
        properties.getGraph().setStudentReportVersion(AiAgentProperties.Graph.STUDENT_REPORT_V2);
        properties.getGraph().setCoachReportVersion(AiAgentProperties.Graph.REPORT_V2);
        properties.getGraph().setSchoolReportVersion(AiAgentProperties.Graph.REPORT_V2);
        properties.getGraph().setAdminReportVersion(AiAgentProperties.Graph.REPORT_V2);
        properties.getGraph().setFactGroundedInsightsEnabled(true);

        AiAgentRunService runService = mock(AiAgentRunService.class);
        when(runService.start(any(), any(), any(), any(), anyLong())).thenReturn(901L);
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any())).thenReturn(901L);
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any(), any())).thenReturn(901L);

        AgentScopeResolver scopeResolver = mock(AgentScopeResolver.class);
        when(scopeResolver.resolve(any())).thenAnswer(inv -> {
            SecurityUser u = inv.getArgument(0);
            return switch (u.getRoleCode()) {
                case "COACH" -> new AgentScope(RoleAgentType.COACH_TEACHING, 1L, 10L, "本校张教练名下");
                case "SCHOOL" -> new AgentScope(RoleAgentType.SCHOOL_OPERATION, 1L, null, "星辰驾校本校范围");
                default -> new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, u.getId(), "平台聚合数据（不含个人明细）");
            };
        });

        List<RoleAgentFactRows.AggregateRow> adminRows = List.of(
                new RoleAgentFactRows.AggregateRow("school_count", "TOTAL", 8, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_total", "TOTAL", 80, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 42, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 21, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_not_approved_total", "TOTAL", 38, AS_OF),
                new RoleAgentFactRows.AggregateRow("appointment_status", "BOOKED", 6, AS_OF),
                new RoleAgentFactRows.AggregateRow("appointment_status", "CANCELLED", 40, AS_OF),
                new RoleAgentFactRows.AggregateRow("appointment_status", "COMPLETED", 152, AS_OF),
                new RoleAgentFactRows.AggregateRow("stale_enrollment", "APPROVED", 9, AS_OF),
                new RoleAgentFactRows.AggregateRow("stale_enrollment", "PENDING", 2, AS_OF),
                new RoleAgentFactRows.AggregateRow("stale_threshold_days", "DAYS", 90, AS_OF),
                new RoleAgentFactRows.AggregateRow("ai_request_total", "TOTAL", 31, AS_OF),
                new RoleAgentFactRows.AggregateRow("ai_failure_total", "TOTAL", 0, AS_OF),
                new RoleAgentFactRows.AggregateRow("rag_index_status", "SUCCESS", 1, AS_OF));

        DrivingAgentToolRegistry drivingTools = new DrivingAgentToolRegistry(List.of(
                drivingTool(StudentProfileTool.NAME, ctx -> new StudentProfileTool.Result(
                        true, "ok", "学员小明", 1, true, TODAY.minusDays(20), "星辰驾校", "张教练")),
                drivingTool(MockExamStatsTool.NAME, ctx -> new MockExamStatsTool.Stats(
                        1, 5, 84.0, 86, 40.0, List.of(78, 86), "上升",
                        List.of(11L), List.of("高速公路"), List.of("单选题"))),
                drivingTool(WrongBookTool.NAME, ctx -> new WrongBookTool.Result(
                        1, 10, 14, List.of(), Map.of("高速公路", 10), Map.of("单选题", 10))),
                drivingTool(StudentQuestionActionTool.NAME, ctx -> new StudentQuestionActionTool.Result(
                        1, 2, 1, Map.of("高速公路", 2), Map.of("高速公路", 1))),
                drivingTool(StudentProgressContextTool.NAME, ctx -> new StudentProgressContextTool.Result(
                        TODAY.plusDays(10), "APPROVED", "城东考场", 0, List.of(),
                        1, AS_OF.plusDays(2), 2, new BigDecimal("4"))),
                drivingTool(DrivingKnowledgeTool.NAME, ctx -> new DrivingKnowledgeTool.Result(List.of()))));

        Map<String, RoleAgentType> owners = new LinkedHashMap<>();
        for (RoleAgentAnalysisType type : RoleAgentAnalysisType.values()) {
            owners.putIfAbsent(type.factToolName(), type.roleAgentType());
            type.fixedToolNames().forEach(name -> owners.putIfAbsent(name, type.roleAgentType()));
        }
        RoleAgentToolRegistry roleTools = new RoleAgentToolRegistry(
                owners.entrySet().stream()
                        .<RoleAgentTool>map(entry -> new RoleAgentTool() {
                            @Override
                            public String name() {
                                return entry.getKey();
                            }

                            @Override
                            public RoleAgentType owner() {
                                return entry.getValue();
                            }

                            @Override
                            public RoleAgentFactBundle execute(RoleAgentToolContext context) {
                                if (entry.getValue() == RoleAgentType.ADMIN_GOVERNANCE) {
                                    return new RoleAgentFactBundle(
                                            context.analysisType(), List.of(), List.of(),
                                            adminRows, List.of(), List.of(), List.of(), AS_OF);
                                }
                                return new RoleAgentFactBundle(
                                        context.analysisType(), List.of(), List.of(),
                                        List.of(), List.of(), List.of(), List.of(), AS_OF);
                            }
                        })
                        .toList());

        CoachStudentDetailCollector coachCollector = mock(CoachStudentDetailCollector.class);
        CoachStudentDetailFacts.StudentPortrait stuA = new CoachStudentDetailFacts.StudentPortrait(
                101L, 1001L, "学员林明", 2, TODAY.minusDays(45),
                new CoachStudentDetailFacts.SubjectMockStats(1, 3, 92.0, 95, 100.0, 4, 1, AS_OF.minusDays(20)),
                CoachStudentDetailFacts.SubjectMockStats.empty(4),
                List.of(new CoachStudentDetailFacts.SubjectRealExamStats("SUBJECT2", 3, 2, 0, "FAILED", 75, TODAY.minusDays(3), null)),
                "SUBJECT2", 3, 2, "SUBJECT2", "FAILED", 75, TODAY.minusDays(3),
                null, null, 1, 2.5, 1, 0, 5, 10.5, 82.5, TODAY.minusDays(5), 1, AS_OF.plusDays(1), 5);
        when(coachCollector.collectForCoach(anyLong(), anyLong(), any(), anyInt(), any()))
                .thenReturn(new CoachStudentDetailFacts.Snapshot(1L, 10L, 100L, 30, AS_OF, List.of(stuA)));

        SchoolCoachQualityCollector schoolCollector = mock(SchoolCoachQualityCollector.class);
        SchoolCoachQualityFacts.CoachPortrait c1 = new SchoolCoachQualityFacts.CoachPortrait(
                10L, 100L, "教练王强", "科目二",
                4, 3.2, 3.0, 2, List.of("排队等候时间较长"),
                5, 4, 1, 0, 4, 8.0, 2,
                1, List.of(new SchoolCoachQualityFacts.SubjectRepeatSummary("SUBJECT2", "科目二", 1)),
                6, 2, 33.3, 10, 82.0, 60.0);
        when(schoolCollector.collectForSchool(anyLong(), anyInt(), any()))
                .thenReturn(new SchoolCoachQualityFacts.Snapshot(
                        1L, 365, AS_OF, List.of(c1), 1, Map.of("APPROVED", 12, "PENDING", 1)));

        AiRagProperties aiRag = new AiRagProperties();
        aiRag.setEnabled(false);
        RagContextAssembler ragAssembler = new RagContextAssembler(aiRag, new RagProperties(), mock(RagSearchService.class));
        RoleAgentNarrativeVerifier verifier = new RoleAgentNarrativeVerifier();
        StructuredAuthorRenderer renderer = new StructuredAuthorRenderer(new ObjectMapper(), verifier);
        GraphToolCallbackFactory callbackFactory = new GraphToolCallbackFactory(drivingTools, roleTools, new ObjectMapper());
        AgentGraphRegistry registry = new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(new ClassPathResource("agent-graphs.yml")),
                new AgentGraphConfigurationValidator(drivingTools.names(), roleTools.names(),
                        AgentGraphConfigurationValidator.featureFlags(properties)),
                traced,
                new StudentAgentScopeResolver(),
                scopeResolver,
                callbackFactory,
                properties.getGraph());
        RoleAgentResultAssembler resultAssembler = new RoleAgentResultAssembler();
        L2GraphExecutionPipeline l2Pipeline = new L2GraphExecutionPipeline(
                properties,
                new DeterministicFactCollector(properties, resultAssembler),
                new ConditionalKnowledgeSearchNode(),
                new ToolResultProjector(properties),
                renderer,
                new BusinessDashboardAssembler(),
                resultAssembler,
                ragAssembler,
                (RagSearchService) null,
                verifier,
                new RoleAgentNarrativeTemplates(),
                null,
                null,
                null,
                coachCollector,
                new CoachStudentMonitorEngine(),
                schoolCollector,
                new SchoolCoachMonitorEngine());

        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("l2Pipeline", l2Pipeline);
        beanFactory.addBean("dashboardAssembler", new BusinessDashboardAssembler());
        beanFactory.addBean("roleTools", roleTools);

        return new AgentGraphExecutionService(
                properties,
                registry,
                traced,
                new RoleAgentProfileRegistry(),
                scopeResolver,
                new StudentAgentScopeResolver(),
                drivingTools,
                new RoleAgentFactCollector(roleTools, resultAssembler),
                resultAssembler,
                ragAssembler,
                runService,
                null,
                null,
                beanFactory.getBeanProvider(com.jiakao.ydt.agent.graph.trajectory.TrajectoryStructuredLogger.class),
                beanFactory.getBeanProvider(L2GraphExecutionPipeline.class),
                beanFactory.getBeanProvider(BusinessDashboardAssembler.class),
                beanFactory.getBeanProvider(RoleAgentToolRegistry.class),
                beanFactory.getBeanProvider(com.jiakao.ydt.agent.sse.AgentRunEventHub.class));
    }

    private static DrivingAgentTool drivingTool(String name, Function<DrivingAgentToolContext, Object> fn) {
        return new DrivingAgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Object execute(DrivingAgentToolContext context) {
                return fn.apply(context);
            }
        };
    }
}
