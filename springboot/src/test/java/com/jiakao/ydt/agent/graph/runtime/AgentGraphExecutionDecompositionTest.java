package com.jiakao.ydt.agent.graph.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.contract.AgentAnalysisOutcome;
import com.jiakao.ydt.agent.contract.OutcomeState;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardAssembler;
import com.jiakao.ydt.agent.failure.ClassifiedFailure;
import com.jiakao.ydt.agent.failure.FailureCategory;
import com.jiakao.ydt.agent.failure.FailureClassifier;
import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.l2.ConditionalKnowledgeSearchNode;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactCollector;
import com.jiakao.ydt.agent.graph.l2.L2GraphExecutionPipeline;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorRenderer;
import com.jiakao.ydt.agent.graph.l2.ToolResultProjector;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.AgentModelRunPin;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.observability.AgentRunMetrics;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.scope.AgentScopeResolver;
import com.jiakao.ydt.agent.role.scope.ScopeUnavailableException;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.sse.AgentRunEventHub;
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.io.ClassPathResource;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * SPEC-06 T6-5 (M3b): Behavior tests for {@link AgentRunPreparationService},
 * {@link AgentGraphRunService}, {@link AgentRunPersistenceService},
 * {@link AgentGraphExecutionService} facade, and {@link L2GraphExecutionPipeline}
 * shared core wiring ({@code FactGate}, {@code FailureClassifier}, {@code DegradationPolicy}).
 */
class AgentGraphExecutionDecompositionTest {

    private AiAgentProperties properties;
    private AiAgentRunService runService;
    private RoleAgentProfileRegistry profileRegistry;

    @BeforeEach
    void setUp() {
        properties = new AiAgentProperties();
        properties.setEnabled(true);
        properties.getRoleAgents().setEnabled(true);
        properties.getRoleAgents().setCoachEnabled(true);
        properties.getRoleAgents().setSchoolEnabled(true);
        properties.getRoleAgents().setAdminEnabled(true);

        runService = mock(AiAgentRunService.class);
        when(runService.start(any(), any(), any(), any(), anyLong())).thenReturn(701L);
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any())).thenReturn(701L);
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any(), any())).thenReturn(701L);

        profileRegistry = new RoleAgentProfileRegistry();
    }

    @Test
    void preparationServiceResolvesModelBeforeCreatingRunningRowAndRejectsMissingAdmission() {
        AgentModelResolver resolver = mock(AgentModelResolver.class);
        when(resolver.resolve("STUDENT")).thenThrow(new BusinessException("模型配置不可用"));

        AgentRunPreparationService prep = new AgentRunPreparationService(
                properties, profileRegistry, runService, resolver);

        SecurityUser student = new SecurityUser(101L, "stu", "", "STUDENT", null, true);
        AgentGraphRequest request = AgentGraphRequest.forStudent("STUDY_PLAN", "复习标志", 30, 1, 3);

        assertThatThrownBy(() -> prep.prepareSync(student, request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("模型配置不可用");
        verifyNoInteractions(runService);

        // Admission null or not held must fail before touching resolver or runService
        assertThatThrownBy(() -> prep.prepareAsync(student, request, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("容量租约");
        AgentGraphAsyncExecutor.Admission released = mock(AgentGraphAsyncExecutor.Admission.class);
        when(released.isHeld()).thenReturn(false);
        assertThatThrownBy(() -> prep.prepareAsync(student, request, released))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("容量租约");
        verifyNoInteractions(runService);

        // Valid held admission resolves model once and creates RUNNING row with graphId & pin
        ResolvedAgentModelConfig resolved = new ResolvedAgentModelConfig(
                AgentModelScope.GLOBAL,
                AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com",
                "qwen-plus",
                "sk-test",
                "h".repeat(64),
                "https://dashscope.aliyuncs.com",
                1, null, 1,
                AgentModelConfigSource.GLOBAL);
        org.mockito.Mockito.doReturn(resolved).when(resolver).resolve("STUDENT");
        AgentGraphAsyncExecutor.Admission held = mock(AgentGraphAsyncExecutor.Admission.class);
        when(held.isHeld()).thenReturn(true);

        AgentGraphExecutionService.Prepared prepared = prep.prepareAsync(student, request, held);

        assertThat(prepared.runId()).isEqualTo(701L);
        assertThat(prepared.graphId()).isEqualTo(AgentGraphExecutionService.STUDENT_GRAPH_ID);
        assertThat(prepared.modelSnapshot()).isSameAs(resolved);
        verify(runService).start(eq(student), eq("STUDENT_DRIVING"), anyString(), any(),
                anyLong(), anyLong(), eq(AgentGraphExecutionService.STUDENT_GRAPH_ID), any(AgentModelRunPin.class));
    }

    @Test
    void persistenceServiceFallsBackWhenTrajectoryEncodingFailsAndPublishesSseTerminalEvents() {
        AgentRunEventHub eventHub = mock(AgentRunEventHub.class);
        AgentRunPersistenceService persistence = new AgentRunPersistenceService(runService, eventHub);

        SecurityUser coach = new SecurityUser(201L, "coach", "", "COACH", 11L, true);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("coach_teaching_graph", "COACH");
        recorder.useRunId(702L);
        recorder.recordTool("COACH_FACTS", "{}", true, "ok");

        doThrow(new BusinessException("Agent 轨迹序列化失败"))
                .doNothing()
                .when(runService)
                .complete(any(), eq(702L), any(), any(), anyBoolean(), any(), any(), any(), any());

        AgentOrchestration orch = new AgentOrchestration(
                "coach_teaching_graph", "COACH", 1, 1, 10L, 5L, 15L, "teaching_plan_author", "", false, "");

        persistence.persistSuccess(
                coach, 702L, "COACH", "coach_teaching_graph",
                Map.of("ok", true), List.of(), false, "摘要", orch, recorder, null, System.nanoTime());

        // First call with trajectory failed -> second call fell back to null trajectory
        verify(runService, times(2)).complete(
                eq(coach), eq(702L), any(), any(), eq(false), eq("摘要"),
                eq("coach_teaching_graph"), eq(orch), any());
        verify(runService).complete(
                eq(coach), eq(702L), any(), any(), eq(false), eq("摘要"),
                eq("coach_teaching_graph"), eq(orch), isNull());
        verify(eventHub).publishCompleted(eq(702L), eq("COACH"), eq("coach_teaching_graph"),
                eq("SUCCEEDED"), eq(false), anyLong());

        // Failure persistence fallback + publishFailed
        doThrow(new BusinessException("Agent 轨迹编码失败"))
                .doNothing()
                .when(runService)
                .fail(any(), eq(703L), anyString(), anyString(), any(), any(), any());
        ClassifiedFailure classified = FailureClassifier.classify(new ScopeUnavailableException("internal secret"));
        persistence.persistFailure(coach, 703L, "COACH", "coach_teaching_graph", recorder, classified, List.of());

        verify(runService).fail(eq(coach), eq(703L), eq("SCOPE_UNAVAILABLE"),
                eq("当前身份范围不可用"), any(), eq("coach_teaching_graph"), isNull());
        verify(eventHub).publishFailed(703L, "COACH", "coach_teaching_graph", "当前身份范围不可用");
    }

    @Test
    void executionFacadeCoordinatesPreparationRunAndPersistenceInOrderAndClassifiesFailure() {
        AgentRunPreparationService prep = mock(AgentRunPreparationService.class);
        AgentGraphRunService runSvc = mock(AgentGraphRunService.class);
        AgentRunPersistenceService persistSvc = mock(AgentRunPersistenceService.class);

        AgentGraphExecutionService facade = new AgentGraphExecutionService(prep, runSvc, persistSvc);

        SecurityUser student = new SecurityUser(101L, "stu", "", "STUDENT", null, true);
        AgentGraphRequest request = AgentGraphRequest.forStudent("STUDY_PLAN", "复习", 30, 1, 3)
                .withEntrance(AgentGraphExecutionService.STUDENT_GRAPH_ID, AgentGraphExecutionService.STUDENT_AGENT_TYPE);
        AgentGraphExecutionService.Prepared prepared = AgentGraphExecutionService.signedPrepared(
                student, request, 801L, "req-1", System.nanoTime() + 30_000_000_000L);

        when(prep.prepareSync(student, request)).thenReturn(prepared);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        when(runSvc.createRunRecorder(prepared)).thenReturn(recorder);
        when(runSvc.effectiveRoleCode(prepared)).thenReturn("STUDENT");

        AgentGraphResult graphResult = new AgentGraphResult(
                "student_driving_graph", AgentGraphResult.STATUS_COMPLETED, "## 交付物",
                new AgentOrchestration("student_driving_graph", "STUDENT", 1, 1, 10, 5, 15,
                        "study_plan_author", "", false, ""),
                List.of());
        AgentAnalysisOutcome outcome = new AgentAnalysisOutcome(
                801L, "STUDENT", "STUDENT_DRIVING", "student_driving_graph",
                OutcomeState.SUCCEEDED, null, AgentAnalysisOutcome.Delivery.of("摘要", "## 交付物"),
                AgentAnalysisOutcome.FactView.empty(), List.of(), null, null);
        AgentGraphExecutionService.Execution execution = new AgentGraphExecutionService.Execution(
                801L, "student_driving_graph", "STUDENT_DRIVING", graphResult,
                new AgentGraphResultAssembler.Assembly(graphResult, AgentCompatibilityFormatter.Narrative.empty(), false, ""),
                recorder,
                new RoleAgentFactBundle(RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                        List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), LocalDateTime.now()),
                null, null, outcome);
        AgentGraphRunService.RunOutput runOutput = new AgentGraphRunService.RunOutput(
                execution, Map.of("ok", true), List.<AiAgentToolTrace>of(),
                false, "摘要", graphResult.orchestration(), recorder, null);
        when(runSvc.execute(prepared, recorder)).thenReturn(runOutput);

        AgentGraphExecutionService.Execution actual = facade.executeSync(student, request);
        assertThat(actual).isSameAs(execution);
        assertThat(actual.outcome()).isSameAs(outcome);

        var order = inOrder(prep, runSvc, persistSvc);
        order.verify(prep).prepareSync(student, request);
        order.verify(runSvc).execute(prepared, recorder);
        order.verify(persistSvc).persistSuccess(
                eq(student), eq(801L), eq("STUDENT"), eq("student_driving_graph"),
                any(), any(), eq(false), eq("摘要"), eq(graphResult.orchestration()),
                eq(recorder), isNull(), anyLong(), eq("持久化运行结果"));

        // Failure path delegates classification to FailureClassifier & persistFailure
        when(runSvc.execute(prepared, recorder)).thenThrow(new SecurityException("denied token sk-secret123456"));
        assertThatThrownBy(() -> facade.executeSync(student, request))
                .isInstanceOf(SecurityException.class);
        verify(persistSvc).persistFailure(
                eq(student), eq(801L), eq("STUDENT"), eq("student_driving_graph"),
                eq(recorder),
                eq(FailureClassifier.classify(new SecurityException("denied token sk-secret123456"))),
                any());
    }

    @Test
    void l2PipelineUsesSharedFailureClassifierAndFactGateWithoutAdHocDrift() {
        DrivingAgentToolRegistry drivingTools = new DrivingAgentToolRegistry(List.of(
                drivingTool(StudentProfileTool.NAME, ctx -> new StudentProfileTool.Result(true, "ok", "学员测试")),
                drivingTool(MockExamStatsTool.NAME, ctx -> new MockExamStatsTool.Stats(
                        1, 2, 85.0, 88, 100.0, List.of(82, 88), "稳定",
                        List.of(), List.of("交通标志"), List.of("单选题"))),
                drivingTool(WrongBookTool.NAME, ctx -> new WrongBookTool.Result(
                        1, 2, 3, List.of(), Map.of("交通标志", 2), Map.of("单选题", 2))),
                drivingTool(DrivingKnowledgeTool.NAME, ctx -> new DrivingKnowledgeTool.Result(List.of()))));

        com.jiakao.ydt.agent.role.facts.RoleAgentFactReader emptyReader =
                new com.jiakao.ydt.agent.role.facts.RoleAgentFactReader(
                        mock(com.jiakao.ydt.mapper.RoleAgentFactMapper.class));
        RoleAgentToolRegistry roleTools = new RoleAgentToolRegistry(emptyReader);

        AgentScopeResolver scopeResolver = mock(AgentScopeResolver.class);
        when(scopeResolver.resolve(any())).thenReturn(
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 2001L, "本人名下学员"));

        // Model always fails with auth error (401) -> FailureClassifier classifies PROVIDER_AUTH -> safe degraded message
        ChatModel authFailingModel = new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                throw new IllegalStateException("401 Unauthorized invalid_api_key sk-secret123456");
            }

            @Override
            public Flux<ChatResponse> stream(Prompt prompt) {
                return Flux.empty();
            }
        };
        TracedChatModel traced = new TracedChatModel(authFailingModel, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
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

        properties.getGraph().setDeterministicFactsEnabled(true);
        properties.getGraph().setStructuredAuthorEnabled(true);

        RoleAgentResultAssembler resultAssembler = new RoleAgentResultAssembler();
        DeterministicFactCollector collector = new DeterministicFactCollector(properties, resultAssembler);
        L2GraphExecutionPipeline l2Pipeline = new L2GraphExecutionPipeline(
                properties,
                collector,
                new ConditionalKnowledgeSearchNode(),
                new ToolResultProjector(properties),
                new StructuredAuthorRenderer(new ObjectMapper(), new RoleAgentNarrativeVerifier()),
                new BusinessDashboardAssembler(),
                resultAssembler,
                new RagContextAssembler(new AiRagProperties(), new RagProperties(), mock(RagSearchService.class)),
                (RagSearchService) null,
                new RoleAgentNarrativeVerifier(),
                new RoleAgentNarrativeTemplates());

        AgentTrajectoryRecorder studentRecorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        L2GraphExecutionPipeline.L2Outcome studentOutcome = l2Pipeline.executeStudent(
                901L,
                new SecurityUser(1001L, "stu", "", "STUDENT", null, true),
                AgentGraphRequest.forStudent("STUDY_PLAN", "巩固交通标志", 30, 1, 3),
                new StudentAgentScopeResolver.StudentScope(1001L, "STUDENT", "当前登录学员本人的数据", 30),
                registry.definition("student_driving_graph"),
                drivingTools,
                traced,
                studentRecorder,
                System.nanoTime() + 30_000_000_000L,
                LocalDateTime.now(),
                registry.contractVersion(),
                registry.sharedWritingContract());

        assertThat(studentOutcome.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(studentOutcome.studentResponse().isDegraded()).isTrue();
        assertThat(studentOutcome.studentResponse().getDelivery())
                .doesNotContain("sk-secret123456")
                .contains(AgentGraphResult.DEGRADE_LABEL);

        // Role empty facts still short-circuits via FactGate with 0 LLM calls
        AgentTrajectoryRecorder roleRecorder = new AgentTrajectoryRecorder("coach_teaching_graph", "COACH");
        L2GraphExecutionPipeline.L2Outcome roleNoData = l2Pipeline.executeRole(
                902L,
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 2001L, "本人名下学员"),
                RoleAgentAnalysisType.TEACHING_PLAN,
                AgentGraphRequest.forRole("coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "风险", 30),
                registry.definition("coach_teaching_graph"),
                roleTools,
                new RoleAgentFactCollector(roleTools, resultAssembler),
                traced,
                roleRecorder,
                System.nanoTime() + 30_000_000_000L,
                LocalDateTime.now(),
                registry.contractVersion(),
                registry.sharedWritingContract());

        assertThat(roleNoData.roleResponse().resultState()).isEqualTo("NO_DATA");
        assertThat(roleNoData.roleResponse().degraded()).isFalse();
        assertThat(roleRecorder.llmCallCount()).isZero();
    }

    private static DrivingAgentTool drivingTool(
            String name, java.util.function.Function<DrivingAgentToolContext, Object> fn) {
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

    private static RoleAgentTool roleTool(
            String name, RoleAgentType owner,
            java.util.function.Function<RoleAgentToolContext, RoleAgentFactBundle> fn) {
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
                return fn.apply(context);
            }
        };
    }
}
