package com.jiakao.ydt.agent.graph.l2;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardAssembler;
import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentGraphRunContext;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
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
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.sse.AgentRunEventHub;
import com.jiakao.ydt.agent.sse.AgentRunSseEvent;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.io.ClassPathResource;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * SPEC-04 FR-04-01 / FR-04-06 / FR-04-08 / FR-04-10 / AC-04-01..08 / AC-04-10 / AC-04-12:
 * End-to-end offline tests for L2GraphExecutionPipeline wired into AgentGraphExecutionService
 * plus Supervisor fallback switch, structuredAuthorEnabled rollback switch, and model tiering.
 */
class L2GraphExecutionPipelineTest {

    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 10, 10, 0, 0);

    private AiAgentProperties properties;
    private AiAgentRunService runService;
    private DrivingAgentToolRegistry drivingTools;
    private RoleAgentToolRegistry roleTools;
    private AgentScopeResolver scopeResolver;
    private RagContextAssembler ragAssembler;

    @BeforeEach
    void setUp() {
        properties = new AiAgentProperties();
        properties.setEnabled(true);
        properties.getRoleAgents().setEnabled(true);
        properties.getRoleAgents().setCoachEnabled(true);
        properties.getRoleAgents().setSchoolEnabled(true);
        properties.getRoleAgents().setAdminEnabled(true);
        properties.getGraph().setDeterministicFactsEnabled(true);
        properties.getGraph().setStructuredAuthorEnabled(true);

        runService = mock(AiAgentRunService.class);
        when(runService.start(any(), any(), any(), any(), anyLong())).thenReturn(501L);
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any())).thenReturn(501L);
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any(), any())).thenReturn(501L);

        drivingTools = buildDrivingTools();
        roleTools = buildRoleTools();
        scopeResolver = mock(AgentScopeResolver.class);
        when(scopeResolver.resolve(any())).thenAnswer(invocation -> {
            SecurityUser u = invocation.getArgument(0);
            if ("COACH".equalsIgnoreCase(u.getRoleCode())) {
                return new AgentScope(RoleAgentType.COACH_TEACHING, 11L, u.getId(), "本人名下且同校学员");
            }
            if ("SCHOOL".equalsIgnoreCase(u.getRoleCode())) {
                return new AgentScope(RoleAgentType.SCHOOL_OPERATION, 11L, u.getId(), "本驾校运营范围");
            }
            return new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, u.getId(), "全平台聚合范围");
        });

        AiRagProperties aiRag = new AiRagProperties();
        aiRag.setEnabled(true);
        ragAssembler = new RagContextAssembler(aiRag, new RagProperties(), mock(RagSearchService.class));
    }

    @Test
    void allFourRolesCompleteInOneLlmCallUnderL2WithDashboardAttached() {
        // 1. STUDENT
        ScriptedChatModel studentModel = new ScriptedChatModel(List.of(validStudentJson()));
        AgentGraphExecutionService studentSvc = buildService(studentModel);
        AgentGraphExecutionService.Execution studentExec = studentSvc.executeSync(
                user(1001L, "STUDENT", null),
                AgentGraphRequest.forStudent("STUDY_PLAN", "巩固高速公路错题", 30, 1, 3));

        assertThat(studentExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(studentExec.graphResult().orchestration().llmCallCount()).isEqualTo(1);
        assertThat(studentModel.calls()).hasSize(1);
        assertThat(studentExec.studentResponse()).isNotNull();
        assertThat(studentExec.studentResponse().getDashboard()).isNotNull();
        assertThat(studentExec.studentResponse().getDashboard().metricCards()).hasSize(4);
        assertThat(studentExec.studentResponse().getDelivery()).contains("## 每日题量", "## 下一步行动");
        assertThat(studentExec.recorder().metricsSnapshot(false, null).firstFeedbackMs()).isNotNull();

        // 2. COACH
        ScriptedChatModel coachModel = new ScriptedChatModel(List.of(validCoachJson()));
        AgentGraphExecutionService coachSvc = buildService(coachModel);
        AgentGraphExecutionService.Execution coachExec = coachSvc.executeSync(
                user(2001L, "COACH", 11L),
                AgentGraphRequest.forRole("coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "带教风险", 30));

        assertThat(coachExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(coachExec.graphResult().orchestration().llmCallCount()).isEqualTo(1);
        assertThat(coachExec.roleResponse().dashboard()).isNotNull();
        assertThat(coachExec.roleResponse().dashboard().chartSeries())
                .anyMatch(c -> "risk-segment".equals(c.type()));
        assertThat(coachExec.roleResponse().delivery()).contains("## 本期教学重点", "## 复习节奏");

        // 3. SCHOOL
        ScriptedChatModel schoolModel = new ScriptedChatModel(List.of(validSchoolJson()));
        AgentGraphExecutionService schoolSvc = buildService(schoolModel);
        AgentGraphExecutionService.Execution schoolExec = schoolSvc.executeSync(
                user(3001L, "SCHOOL", 11L),
                AgentGraphRequest.forRole("school_operation_graph", "SCHOOL_OPERATION", "OPERATIONS_PULSE", "负载", 30));

        assertThat(schoolExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(schoolExec.graphResult().orchestration().llmCallCount()).isEqualTo(1);
        assertThat(schoolExec.roleResponse().dashboard()).isNotNull();
        assertThat(schoolExec.roleResponse().delivery()).contains("## 运营结论", "## 数据覆盖范围");

        // 4. ADMIN
        ScriptedChatModel adminModel = new ScriptedChatModel(List.of(validAdminJson()));
        AgentGraphExecutionService adminSvc = buildService(adminModel);
        AgentGraphExecutionService.Execution adminExec = adminSvc.executeSync(
                user(4001L, "ADMIN", null),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "平台治理", 30));

        assertThat(adminExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(adminExec.graphResult().orchestration().llmCallCount()).isEqualTo(1);
        assertThat(adminExec.roleResponse().dashboard()).isNotNull();
        assertThat(adminExec.roleResponse().delivery())
                .contains("## 治理结论", "## AI 治理检查中与本次编排自身相关的观察");
    }

    @Test
    void invalidJsonOrFactViolationRetriesOnceAndSucceedsOnSecondCall() {
        ScriptedChatModel model = new ScriptedChatModel(List.of(
                // 1st call: bad JSON / ungrounded number
                "{not-valid-json",
                // 2nd call: valid JSON
                validCoachJson()));
        AgentGraphExecutionService service = buildService(model);

        AgentGraphExecutionService.Execution exec = service.executeSync(
                user(2001L, "COACH", 11L),
                AgentGraphRequest.forRole("coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "风险", 30));

        assertThat(model.calls()).hasSize(2);
        assertThat(exec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(exec.graphResult().orchestration().llmCallCount()).isEqualTo(2);
        assertThat(exec.assembly().retried()).isTrue();
        assertThat(exec.roleResponse().degraded()).isFalse();
        assertThat(exec.roleResponse().delivery()).contains("## 本期教学重点");
    }

    @Test
    void doubleFailureDegradesGracefullyToNonEmptyChineseReportWithout500() {
        ScriptedChatModel model = new ScriptedChatModel(List.of(
                "{\"sections\":[{\"key\":\"wrong\",\"title\":\"错\",\"markdown\":\"编造999\"}]}",
                "still broken json"));
        AgentGraphExecutionService service = buildService(model);

        AgentGraphExecutionService.Execution exec = service.executeSync(
                user(2001L, "COACH", 11L),
                AgentGraphRequest.forRole("coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "风险", 30));

        assertThat(model.calls()).hasSize(2);
        assertThat(exec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(exec.degraded()).isTrue();
        assertThat(exec.roleResponse().degraded()).isTrue();
        assertThat(exec.roleResponse().delivery())
                .isNotBlank()
                .contains(AgentGraphResult.DEGRADE_LABEL);
        assertThat(exec.roleResponse().dashboard()).isNotNull();
    }

    @Test
    void adminRoleSurgicallyPatchesSingleFailingSectionWithoutDegradingAndRecordsAuditTrace() {
        String oneBadAdmin = validAdminJson().replace(
                "中风险：待处理12条，需关注流转进度。",
                "中风险：虚构999条平台故障，需关注流转进度。");
        String retryStillBad = """
                {"sections":[{"key":"risk_levels","title":"风险分级","markdown":"仍虚构888条异常。"}]}
                """;
        ScriptedChatModel model = new ScriptedChatModel(List.of(oneBadAdmin, retryStillBad));
        AgentGraphExecutionService service = buildService(model);

        AgentGraphExecutionService.Execution exec = service.executeSync(
                user(9001L, "ADMIN", null),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "平台治理", 30));

        assertThat(model.calls()).hasSize(2);
        assertThat(exec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(exec.degraded()).isFalse();
        assertThat(exec.roleResponse().degraded()).isFalse();
        assertThat(exec.roleResponse().delivery())
                .doesNotContain("999", "888", AgentGraphResult.DEGRADE_LABEL)
                .contains("平台已批准35条", "## 风险分级");
        assertThat(exec.recorder().spanEvents().stream()
                .map(e -> e.summary() == null ? "" : e.summary())
                .anyMatch(s -> s.contains("section_patched=risk_levels"))).isTrue();
    }

    @Test
    void structuredAuthorDisabledRollsBackToDirectMarkdownMode() {
        properties.getGraph().setStructuredAuthorEnabled(false);

        String directMarkdown = """
                ## 运营结论
                已批准报名35人，教练陈明带教学员14名、待办预约12项。
                ## 优先级问题清单
                重点复核教练陈明负荷情况，依据教练负荷记录，建议动作：复核排班记录。
                ## 数据覆盖范围
                本次分析覆盖教练负荷与报名状态聚合记录。
                """;
        ScriptedChatModel model = new ScriptedChatModel(List.of(directMarkdown));
        AgentGraphExecutionService service = buildService(model);

        AgentGraphExecutionService.Execution exec = service.executeSync(
                user(3001L, "SCHOOL", 11L),
                AgentGraphRequest.forRole("school_operation_graph", "SCHOOL_OPERATION", "OPERATIONS_PULSE", "运营", 30));

        assertThat(model.calls()).hasSize(1);
        // System prompt must NOT contain JSON schema instruction when structuredAuthorEnabled=false
        String systemPrompt = systemText(model.calls().get(0));
        assertThat(systemPrompt).doesNotContain("[输出结构 Schema]");
        assertThat(exec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(exec.roleResponse().delivery()).contains("## 运营结论");
        assertThat(exec.roleResponse().dashboard()).isNotNull();
    }

    @Test
    void deterministicFactsDisabledRunsLegacySupervisorPathWithModelTieringOnRouterOnly() {
        properties.getGraph().setDeterministicFactsEnabled(false);
        properties.getGraph().getModelTiering().setEnabled(true);
        properties.getGraph().getModelTiering().getRouterModels().put("COACH", "qwen-turbo");

        // Legacy supervisor sequence: route -> coach_roster_expert (no tool) -> route -> teaching_plan_author -> route -> FINISH -> formatter
        SupervisorStubModel stub = new SupervisorStubModel();
        AgentGraphExecutionService service = buildService(stub);

        AgentGraphExecutionService.Execution exec = service.executeSync(
                user(2001L, "COACH", 11L),
                AgentGraphRequest.forRole("coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "风险", 30));

        assertThat(exec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        // Supervisor path ran multiple turns and attached dashboard additively
        assertThat(exec.graphResult().orchestration().turns()).isGreaterThanOrEqualTo(1);
        assertThat(exec.roleResponse().dashboard()).isNotNull();

        // Model tiering check: ROUTE events used "qwen-turbo", while MODEL events (expert/author) stayed on "qwen-plus"!
        List<AgentTrajectoryEvent> routeEvents = exec.recorder().events().stream()
                .filter(e -> AgentTrajectoryEvent.ROUTE.equals(e.event()))
                .toList();
        List<AgentTrajectoryEvent> modelEvents = exec.recorder().events().stream()
                .filter(e -> AgentTrajectoryEvent.MODEL.equals(e.event()))
                .toList();
        assertThat(routeEvents).isNotEmpty().allSatisfy(e -> assertThat(e.model()).isEqualTo("qwen-turbo"));
        assertThat(modelEvents).isNotEmpty().allSatisfy(e ->
                assertThat(e.model()).isEqualTo(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL));
    }

    @Test
    void emptyStudentFactsShortCircuitsL2WithZeroLlmCallsAndNoDataDashboard() {
        DrivingAgentToolRegistry emptyDriving = new DrivingAgentToolRegistry(List.of(
                drivingTool(StudentProfileTool.NAME, ctx ->
                        new StudentProfileTool.Result(true, "学员档案可用", "学员新人")),
                drivingTool(MockExamStatsTool.NAME, ctx ->
                        new MockExamStatsTool.Stats(1, 0, 0.0, null, 0.0, List.of(), "数据不足",
                                List.of(), List.of(), List.of())),
                drivingTool(WrongBookTool.NAME, ctx ->
                        new WrongBookTool.Result(1, 0, 0, List.of(), Map.of(), Map.of())),
                drivingTool(DrivingKnowledgeTool.NAME, ctx ->
                        new DrivingKnowledgeTool.Result(List.of()))));
        this.drivingTools = emptyDriving;

        ScriptedChatModel neverCalled = new ScriptedChatModel(List.of());
        AgentGraphExecutionService service = buildService(neverCalled);

        AgentGraphExecutionService.Execution exec = service.executeSync(
                user(1002L, "STUDENT", null),
                AgentGraphRequest.forStudent("STUDY_PLAN", "", 30, 1, 3));

        assertThat(neverCalled.calls()).isEmpty();
        assertThat(exec.graphResult().orchestration().llmCallCount()).isZero();
        assertThat(exec.studentResponse().getDashboard()).isNotNull();
        assertThat(exec.studentResponse().getDashboard().statusBadge().level()).isEqualTo("NO_DATA");
        assertThat(exec.studentResponse().getDelivery()).contains("## 每日题量", "## 下一步行动");
    }

    @Test
    void l2AsyncExecutionEmitsFullSseLifecycleInOrderWithoutErrors() {
        AgentRunEventHub spyHub = spy(new AgentRunEventHub());
        try {
            when(runService.isRunning(any(), eq(501L))).thenReturn(true);
            ScriptedChatModel studentModel = new ScriptedChatModel(List.of(validStudentJson()));
            AgentGraphExecutionService service = buildService(studentModel, spyHub);
            AgentGraphAsyncExecutor executor = new AgentGraphAsyncExecutor(service, properties, null, spyHub);
            try {
                executor.submit(
                        user(1001L, "STUDENT", null),
                        AgentGraphRequest.forStudent("STUDY_PLAN", "巩固高速公路错题", 30, 1, 3));
                long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
                while (executor.availableCapacity() < executor.totalCapacity() && System.nanoTime() < deadline) {
                    Thread.sleep(20L);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                executor.shutdown();
            }

            var order = inOrder(spyHub);
            order.verify(spyHub).publishAccepted(501L, "STUDENT", "student_driving_graph");
            order.verify(spyHub).publishStageProgress(501L, "STUDENT", "student_driving_graph",
                    AgentRunSseEvent.STAGE_COLLECTING_FACTS, "deterministic_facts", null);
            order.verify(spyHub).publishDashboardPreview(eq(501L), eq("STUDENT"), eq("student_driving_graph"), any());
            order.verify(spyHub).publishStageProgress(501L, "STUDENT", "student_driving_graph",
                    AgentRunSseEvent.STAGE_KNOWLEDGE_SEARCH, DrivingKnowledgeTool.NAME, null);
            order.verify(spyHub).publishAuthorStarted(501L, "STUDENT", "student_driving_graph", "study_plan_author");
            order.verify(spyHub).publishStageProgress(501L, "STUDENT", "student_driving_graph",
                    AgentRunSseEvent.STAGE_VERIFYING, "study_plan_author", null);
            order.verify(spyHub).publishCompleted(eq(501L), eq("STUDENT"), eq("student_driving_graph"),
                    eq("SUCCEEDED"), eq(false), anyLong());
            assertThat(spyHub.activeConnectionCount()).isZero();
        } finally {
            spyHub.shutdown();
        }
    }

    @Test
    void l2AuthorRunContextGrantsFinalAuthorWaitWindowAboveTwentyFiveSecondsOnAsyncBudget() {
        AgentGraphRunContext ctx = L2GraphExecutionPipeline.authorRunContextFor(
                null, "governance_author", Duration.ofSeconds(120));
        assertThat(ctx.maxWaitWindow("governance_author")).isEqualTo(Duration.ofSeconds(60));
        AgentGraphRunContext.Reservation res = ctx.reserve("admin_governance_graph", "governance_author");
        assertThat(res.granted()).isEqualTo(Duration.ofSeconds(60));
    }

    // ------------------------------------------------------------------
    // Wiring & fixtures
    // ------------------------------------------------------------------

    private AgentGraphExecutionService buildService(ChatModel rawModel) {
        return buildService(rawModel, null);
    }

    private AgentGraphExecutionService buildService(ChatModel rawModel, AgentRunEventHub eventHub) {
        TracedChatModel traced = new TracedChatModel(rawModel, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
        GraphToolCallbackFactory toolCallbackFactory =
                new GraphToolCallbackFactory(drivingTools, roleTools, new ObjectMapper());
        AgentGraphRegistry registry = new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(new ClassPathResource("agent-graphs.yml")),
                new AgentGraphConfigurationValidator(drivingTools.names(), roleTools.names(),
                        AgentGraphConfigurationValidator.featureFlags(properties)),
                traced,
                new StudentAgentScopeResolver(),
                scopeResolver,
                toolCallbackFactory,
                properties.getGraph());

        RoleAgentResultAssembler resultAssembler = new RoleAgentResultAssembler();
        DeterministicFactCollector l2Collector = new DeterministicFactCollector(properties, resultAssembler);
        ConditionalKnowledgeSearchNode l2Rag = new ConditionalKnowledgeSearchNode();
        ToolResultProjector projector = new ToolResultProjector(properties);
        StructuredAuthorRenderer renderer = new StructuredAuthorRenderer(new ObjectMapper(), new RoleAgentNarrativeVerifier());
        BusinessDashboardAssembler dashboardAssembler = new BusinessDashboardAssembler();
        L2GraphExecutionPipeline l2Pipeline = new L2GraphExecutionPipeline(
                properties, l2Collector, l2Rag, projector, renderer, dashboardAssembler,
                resultAssembler, ragAssembler, (RagSearchService) null,
                new RoleAgentNarrativeVerifier(), new RoleAgentNarrativeTemplates(), eventHub);

        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("l2Pipeline", l2Pipeline);
        beanFactory.addBean("dashboardAssembler", dashboardAssembler);
        beanFactory.addBean("roleTools", roleTools);
        if (eventHub != null) {
            beanFactory.addBean("eventHub", eventHub);
        }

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
                beanFactory.getBeanProvider(AgentRunEventHub.class));
    }

    private DrivingAgentToolRegistry buildDrivingTools() {
        Map<String, Integer> chapters = new LinkedHashMap<>();
        chapters.put("高速公路", 10);
        chapters.put("交通标志", 4);
        Map<String, Integer> types = new LinkedHashMap<>();
        types.put("单选题", 10);
        types.put("判断题", 4);
        return new DrivingAgentToolRegistry(List.of(
                drivingTool(StudentProfileTool.NAME, ctx ->
                        new StudentProfileTool.Result(true, "学员档案可用", "学员小明")),
                drivingTool(MockExamStatsTool.NAME, ctx ->
                        new MockExamStatsTool.Stats(1, 5, 84.0, 86, 40.0, List.of(80, 86),
                                "上升", List.of(11L), List.of("高速公路", "交通标志"), List.of("单选题", "判断题"))),
                drivingTool(WrongBookTool.NAME, ctx ->
                        new WrongBookTool.Result(1, 14, 18, List.of(), chapters, types)),
                drivingTool(DrivingKnowledgeTool.NAME, ctx ->
                        new DrivingKnowledgeTool.Result(List.of(new RagSearchItem(
                                "question:11", 11L, 1, 2, "高速公路", "高速公路行车注意车距与车速规定。",
                                Map.of(), 0.91f))))));
    }

    private RoleAgentToolRegistry buildRoleTools() {
        Map<String, RoleAgentType> owners = new LinkedHashMap<>();
        for (RoleAgentAnalysisType type : RoleAgentAnalysisType.values()) {
            owners.putIfAbsent(type.factToolName(), type.roleAgentType());
            type.fixedToolNames().forEach(name -> owners.putIfAbsent(name, type.roleAgentType()));
        }
        List<RoleAgentTool> tools = owners.entrySet().stream()
                .map(e -> roleTool(e.getKey(), e.getValue()))
                .toList();
        return new RoleAgentToolRegistry(tools);
    }

    private RoleAgentTool roleTool(String name, RoleAgentType owner) {
        return new RoleAgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public RoleAgentType owner() {
                return owner;
            }

            @Override
            public RoleAgentFactBundle execute(RoleAgentToolContext context) {
                return switch (owner) {
                    case COACH_TEACHING -> new RoleAgentFactBundle(
                            context.analysisType(),
                            List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                                    2L, "学员甲", 2, null, null, "SUBJECT2", 55, "PENDING", true, AS_OF)),
                            List.of(), List.of(),
                            List.of(new RoleAgentFactRows.TheoryPracticeRow(
                                    2L, "学员甲", 1, 6, new BigDecimal("58.0"), 55,
                                    new BigDecimal("50.0"), 5, AS_OF, AS_OF)),
                            List.of(), List.of(), AS_OF);
                    case SCHOOL_OPERATION -> new RoleAgentFactBundle(
                            context.analysisType(),
                            List.of(),
                            List.of(new RoleAgentFactRows.CoachLoadRow(10L, "教练陈明", 14, 12, 20, AS_OF)),
                            List.of(new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 35, AS_OF)),
                            List.of(), List.of(), List.of(), AS_OF);
                    case ADMIN_GOVERNANCE -> new RoleAgentFactBundle(
                            context.analysisType(),
                            List.of(), List.of(),
                            List.of(
                                    new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 35, AS_OF),
                                    new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 12, AS_OF)),
                            List.of(), List.of(), List.of(), AS_OF);
                };
            }
        };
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

    private static SecurityUser user(long id, String role, Long schoolId) {
        return new SecurityUser(id, role.toLowerCase(), "", role, schoolId, true);
    }

    private static String systemText(Prompt prompt) {
        return prompt.getInstructions().stream()
                .filter(SystemMessage.class::isInstance)
                .map(Message::getText)
                .findFirst()
                .orElse("");
    }

    private static String validStudentJson() {
        return """
                {
                  "headline": "本次模拟平均分84分，优先复练高速公路10道错题",
                  "plainActions": [
                    "先复练高速公路10道错题并核对错因",
                    "复练交通标志4道错题与单选题薄弱项"
                  ],
                  "sections": [
                    {"key": "daily_volume", "title": "每日题量", "markdown": "本次分析范围内模拟考试共5次，平均分84分，最近一次86分，错题本累计14题。"},
                    {"key": "review_frequency", "title": "复习频次", "markdown": "复习频次建议保持中档节奏，按常规节奏持续复练并观察后续变化。"},
                    {"key": "wrong_type_dist", "title": "错题类型分布", "markdown": "单选题10题，判断题4题，其中单选题错题最多、判断题其次。"},
                    {"key": "weak_chapter_dist", "title": "薄弱章节分布", "markdown": "高速公路10题，交通标志4题，高速公路错题最多。"},
                    {"key": "targeted_practice", "title": "针对性练习动作", "markdown": "动作：复练高速公路与单选题；目标：该类在错题中最多；完成标准：同类型题能连续两次做对。"},
                    {"key": "daily_advice", "title": "每日练习建议", "markdown": "第一阶段：复练高速公路错题，时长档位常规，完成标准为错题能独立答对。\\n第二阶段：复习交通标志要点，时长档位短，完成标准为易混标志不再混淆。\\n第三阶段：核对判断题错因，时长档位常规，完成标准为连续两次做对。"},
                    {"key": "next_actions", "title": "下一步行动", "markdown": "1. 核对高速公路10道错题并记录错因。\\n2. 复练交通标志4道错题并观察正确率变化。\\n3. 复习单选题易错点并做好留档。"}
                  ]
                }
                """;
    }

    private static String validCoachJson() {
        return """
                {
                  "headline": "学员甲最近模拟55分，需重点关注理论复练",
                  "plainActions": ["复核学员甲最近模拟55分的错题记录"],
                  "sections": [
                    {"key": "teaching_focus", "title": "本期教学重点", "markdown": "重点关注学员甲，最近模拟55分、平均分58分。"},
                    {"key": "student_groups", "title": "按优先级排序的学员分组建议", "markdown": "优先组：学员甲（模拟6次、通过率50%）。"},
                    {"key": "training_actions", "title": "每个重点对应的训练动作", "markdown": "复核学员甲错题5条记录，安排专项复练。"},
                    {"key": "review_rhythm", "title": "复习节奏", "markdown": "按常规节奏观察学员甲后续模拟成绩变化。"}
                  ]
                }
                """;
    }

    private static String validSchoolJson() {
        return """
                {
                  "headline": "教练陈明带教14名学员，需复核负荷状态",
                  "plainActions": ["复核教练陈明排班与学员负荷记录"],
                  "sections": [
                    {"key": "operation_conclusion", "title": "运营结论", "markdown": "已批准报名35人，教练陈明带教学员14名、待办预约12项。"},
                    {"key": "priority_issues", "title": "优先级问题清单", "markdown": "重点复核教练陈明负荷情况，依据教练负荷记录，建议动作：复核排班记录。"},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "本次分析覆盖教练负荷与报名状态聚合记录。"}
                  ]
                }
                """;
    }

    private static String validAdminJson() {
        return """
                {
                  "headline": "平台已批准报名35条、待处理12条",
                  "plainActions": ["复核待处理报名12条的审核进度"],
                  "sections": [
                    {"key": "governance_conclusion", "title": "治理结论", "markdown": "平台已批准35条、待处理12条。"},
                    {"key": "risk_levels", "title": "风险分级", "markdown": "中风险：待处理12条，需关注流转进度。"},
                    {"key": "evidence_sources", "title": "证据来源", "markdown": "指标全部来自平台聚合报名状态记录。"},
                    {"key": "recommended_handling", "title": "建议处置", "markdown": "需人工复核待处理12条记录的审核进度。"},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "本次分析覆盖平台聚合报名统计，不含个人明细。"},
                    {"key": "ai_orchestration_notes", "title": "AI 治理检查中与本次编排自身相关的观察", "markdown": "本次编排仅基于只读聚合事实生成报告，未涉及写操作。"}
                  ]
                }
                """;
    }

    static final class ScriptedChatModel implements ChatModel {

        private final Deque<String> replies;
        private final List<Prompt> calls = new CopyOnWriteArrayList<>();

        ScriptedChatModel(List<String> replies) {
            this.replies = new ArrayDeque<>(replies);
        }

        List<Prompt> calls() {
            return List.copyOf(calls);
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            calls.add(prompt);
            String reply = replies.isEmpty() ? "" : replies.removeFirst();
            return new ChatResponse(List.of(new Generation(new AssistantMessage(reply))));
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(call(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().model("stub").build();
        }
    }

    static final class SupervisorStubModel implements ChatModel {

        private boolean expertDone;

        @Override
        public ChatResponse call(Prompt prompt) {
            String system = systemText(prompt);
            String all = prompt.getInstructions().stream()
                    .map(Message::getText).filter(java.util.Objects::nonNull)
                    .collect(java.util.stream.Collectors.joining("\n"));
            if (all.contains("兼容格式化器")) {
                return resp("{}");
            }
            if (system.contains("Allowed targets:")) {
                if (all.contains("final author is locked")) {
                    return resp("{\"agent\":\"FINISH\"}");
                }
                if (!expertDone) {
                    return resp("{\"agent\":\"coach_roster_expert\"}");
                }
                return resp("{\"agent\":\"teaching_plan_author\"}");
            }
            if (!expertDone) {
                expertDone = true;
                return resp("学员甲：最近模拟成绩55，平均分58。");
            }
            return resp("## 本期教学重点\n学员甲最近模拟55分，平均分58分。\n## 按优先级排序的学员分组建议\n学员甲。\n## 每个重点对应的训练动作\n复核学员甲错题5条记录。\n## 复习节奏\n按常规节奏观察。");
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(call(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().model("stub").build();
        }

        private static ChatResponse resp(String text) {
            return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
        }
    }
}
