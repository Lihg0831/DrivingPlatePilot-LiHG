package com.jiakao.ydt.agent.graph.l2;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardAssembler;
import com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentAsyncSubmission;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.AgentModelTieringPolicy;
import com.jiakao.ydt.agent.graph.runtime.AgentProviderFailureException;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryStructuredLogger;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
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
import com.jiakao.ydt.agent.tool.DrivingAgentTool;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.controller.AiAgentRunController;
import com.jiakao.ydt.dto.aihistory.AiAgentRunDetail;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * SPEC-04 T4-10 / §16.2 / AC-04-07 / AC-04-10：
 * 独立回退开关全矩阵演练与节点级模型分层验证。
 *
 * <p>覆盖的独立回退与分层维度：</p>
 * <ol>
 *   <li>{@code deterministicFactsEnabled=false}：四角色全部严格回退旧 Supervisor 拓扑（0 次 L2 调用）；</li>
 *   <li>{@code deterministicFactsEnabled=true} + {@code deterministicFactsRoles=["COACH"]}：
 *       仅 {@code COACH} 走 L2（1–2 次 LLM 调用），{@code STUDENT}/{@code SCHOOL}/{@code ADMIN} 严格回退旧 Supervisor；</li>
 *   <li>{@code structuredAuthorEnabled=false}：L2 下回退 Markdown 直出并仍通过事实门禁；</li>
 *   <li>{@code toolDistillationEnabled=false}：L2 下跳过激进裁剪，同时仍强制保留密钥/PII/SQL 脱敏；</li>
 *   <li>{@code streamProgressEnabled=false}：SSE 端点以 503 拒绝并引导轮询，异步提交与 1 秒轮询详情正常完成；</li>
 *   <li>{@code modelTiering.enabled=true/false}：开启时仅 {@code ROUTER} 走路由模型、{@code EXPERT}/{@code AUTHOR} 保持质量模型，
 *       供应商失败时绝不跨供应商切换；关闭时全链路恢复统一质量模型。</li>
 * </ol>
 */
class Stage4RollbackAndTieringDrillTest {

    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 12, 10, 0, 0);

    private AiAgentProperties properties;
    private AiAgentRunService runService;
    private DrivingAgentToolRegistry drivingTools;
    private RoleAgentToolRegistry roleTools;
    private AgentScopeResolver scopeResolver;
    private RagContextAssembler ragAssembler;
    private final AtomicLong runIdSeq = new AtomicLong(8000L);

    @BeforeEach
    void setUp() {
        properties = new AiAgentProperties();
        properties.setEnabled(true);
        properties.getRoleAgents().setEnabled(true);
        properties.getRoleAgents().setCoachEnabled(true);
        properties.getRoleAgents().setSchoolEnabled(true);
        properties.getRoleAgents().setAdminEnabled(true);
        properties.getGraph().setSyncMaxExecutionMillis(40_000L);
        properties.getGraph().setAsyncMaxExecutionMillis(120_000L);
        properties.getGraph().setDeterministicFactsEnabled(true);
        properties.getGraph().setStructuredAuthorEnabled(true);
        properties.getGraph().setToolDistillationEnabled(true);
        properties.getGraph().setStreamProgressEnabled(true);

        runService = mock(AiAgentRunService.class);
        when(runService.start(any(), any(), any(), any(), anyLong())).thenAnswer(i -> runIdSeq.incrementAndGet());
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong())).thenAnswer(i -> runIdSeq.incrementAndGet());
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any())).thenAnswer(i -> runIdSeq.incrementAndGet());
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any(), any())).thenAnswer(i -> runIdSeq.incrementAndGet());

        drivingTools = buildDrivingTools("学员档案可用。", "学员小明");
        roleTools = buildRoleTools();
        scopeResolver = mock(AgentScopeResolver.class);
        when(scopeResolver.resolve(any())).thenAnswer(inv -> {
            SecurityUser u = inv.getArgument(0);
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

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------
    // Knob 1: deterministicFactsEnabled = false -> strictly legacy Supervisor (0 L2 calls)
    // ------------------------------------------------------------------

    @Test
    void deterministicFactsDisabledRoutesStrictlyToLegacySupervisorWithZeroL2Calls() {
        properties.getGraph().setDeterministicFactsEnabled(false);

        DualModeStubChatModel model = new DualModeStubChatModel();
        WiredHarness harness = buildHarness(model, null);

        AgentGraphExecutionService.Execution studentExec = harness.service().executeSync(
                user(1001L, "STUDENT", null),
                AgentGraphRequest.forStudent("STUDY_PLAN", "巩固高速公路错题", 30, 1, 3));
        AgentGraphExecutionService.Execution coachExec = harness.service().executeSync(
                user(2001L, "COACH", 11L),
                AgentGraphRequest.forRole("coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "带教风险", 30));

        verifyNoInteractions(harness.l2PipelineSpy());
        assertThat(studentExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(coachExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(countEvents(studentExec, AgentTrajectoryEvent.ROUTE)).isGreaterThanOrEqualTo(1);
        assertThat(countEvents(coachExec, AgentTrajectoryEvent.ROUTE)).isGreaterThanOrEqualTo(1);
        assertThat(studentExec.studentResponse().getDashboard()).isNotNull();
        assertThat(coachExec.roleResponse().dashboard()).isNotNull();
    }

    // ------------------------------------------------------------------
    // Knob 2: deterministicFactsRoles = ["COACH"] -> COACH uses L2, others fallback to Supervisor
    // ------------------------------------------------------------------

    @Test
    void roleScopedDeterministicFactsRoutesOnlyCoachToL2AndOthersToLegacySupervisor() {
        properties.getGraph().setDeterministicFactsEnabled(true);
        properties.getGraph().setDeterministicFactsRoles(List.of("COACH"));

        DualModeStubChatModel model = new DualModeStubChatModel();
        WiredHarness harness = buildHarness(model, null);

        // COACH -> L2 (1-2 LLM calls, 0 ROUTE events)
        AgentGraphExecutionService.Execution coachExec = harness.service().executeSync(
                user(2001L, "COACH", 11L),
                AgentGraphRequest.forRole("coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "带教风险", 30));
        assertThat(coachExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(coachExec.graphResult().orchestration().llmCallCount()).isBetween(1, 2);
        assertThat(countEvents(coachExec, AgentTrajectoryEvent.ROUTE)).isZero();
        assertThat(coachExec.roleResponse().dashboard()).isNotNull();

        // STUDENT / SCHOOL / ADMIN -> Legacy Supervisor (ROUTE events > 0, no L2 calls for them)
        AgentGraphExecutionService.Execution studentExec = harness.service().executeSync(
                user(1001L, "STUDENT", null),
                AgentGraphRequest.forStudent("STUDY_PLAN", "巩固高速公路错题", 30, 1, 3));
        AgentGraphExecutionService.Execution schoolExec = harness.service().executeSync(
                user(3001L, "SCHOOL", 11L),
                AgentGraphRequest.forRole("school_operation_graph", "SCHOOL_OPERATION", "OPERATIONS_PULSE", "负载", 30));
        AgentGraphExecutionService.Execution adminExec = harness.service().executeSync(
                user(4001L, "ADMIN", null),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "治理", 30));

        assertThat(studentExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(schoolExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(adminExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);

        assertThat(countEvents(studentExec, AgentTrajectoryEvent.ROUTE)).isGreaterThanOrEqualTo(1);
        assertThat(countEvents(schoolExec, AgentTrajectoryEvent.ROUTE)).isGreaterThanOrEqualTo(1);
        assertThat(countEvents(adminExec, AgentTrajectoryEvent.ROUTE)).isGreaterThanOrEqualTo(1);

        // L2 pipeline was invoked ONLY once (for COACH), never for STUDENT/SCHOOL/ADMIN
        verify(harness.l2PipelineSpy(), times(0)).executeStudent(
                anyLong(), any(), any(), any(), any(), any(), any(), any(), anyLong(), any(), any(), any());
        verify(harness.l2PipelineSpy(), times(1)).executeRole(
                anyLong(), any(), any(), any(), any(), any(), any(), any(), any(), anyLong(), any(), any(), any());
    }

    // ------------------------------------------------------------------
    // Knob 3: structuredAuthorEnabled = false under L2 -> direct Markdown output + verification
    // ------------------------------------------------------------------

    @Test
    void structuredAuthorDisabledUnderL2FallsBackToDirectMarkdownAndPassesVerification() {
        properties.getGraph().setDeterministicFactsEnabled(true);
        properties.getGraph().setStructuredAuthorEnabled(false);

        DualModeStubChatModel model = new DualModeStubChatModel();
        WiredHarness harness = buildHarness(model, null);

        AgentGraphExecutionService.Execution exec = harness.service().executeSync(
                user(3001L, "SCHOOL", 11L),
                AgentGraphRequest.forRole("school_operation_graph", "SCHOOL_OPERATION", "OPERATIONS_PULSE", "运营", 30));

        assertThat(exec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(exec.degraded()).isFalse();
        assertThat(exec.graphResult().orchestration().llmCallCount()).isEqualTo(1);
        assertThat(countEvents(exec, AgentTrajectoryEvent.ROUTE)).isZero();
        assertThat(model.recordedPrompts()).hasSize(1);
        String systemPrompt = systemText(model.recordedPrompts().get(0));
        assertThat(systemPrompt).doesNotContain("[输出结构 Schema]");
        assertThat(systemPrompt).doesNotContain("请严格只返回一个合法 JSON 对象");
        assertThat(exec.roleResponse().delivery()).contains("## 运营结论", "## 优先级问题清单", "## 数据覆盖范围");
        assertThat(exec.roleResponse().dashboard()).isNotNull();
    }

    // ------------------------------------------------------------------
    // Knob 4: toolDistillationEnabled = false under L2 -> bypasses aggressive distillation, keeps secret/SQL redaction
    // ------------------------------------------------------------------

    @Test
    void toolDistillationDisabledBypassesAggressiveDistillationWhilePreservingSecretAndSqlRedaction() {
        properties.getGraph().setDeterministicFactsEnabled(true);
        properties.getGraph().setToolDistillationEnabled(false);

        String longProfileWithHtmlAndSecrets =
                "<div>" + "高速公路练习备注说明。".repeat(30)
                        + " 调试密钥 sk-secret1234567890abcd "
                        + " 手机 13812345678 "
                        + " SELECT * FROM biz_user WHERE id = 1;</div>";
        this.drivingTools = buildDrivingTools(longProfileWithHtmlAndSecrets, "学员小明");

        // 1. Direct projector contract verification
        ToolResultProjector projector = new ToolResultProjector(properties);
        assertThat(projector.isDistillationEnabled()).isFalse();
        Map<String, Object> rawMap = new LinkedHashMap<>();
        rawMap.put("debug_trace", "keep-non-secret-when-distillation-off");
        rawMap.put("note", longProfileWithHtmlAndSecrets);
        ToolResultProjector.DistilledMapResult mapRes = projector.projectMap(rawMap, false);
        assertThat(mapRes.truncated()).isFalse();
        assertThat(mapRes.fields()).containsKey("debug_trace");
        String sanitizedNote = String.valueOf(mapRes.fields().get("note"));
        assertThat(sanitizedNote).contains("<div>");
        assertThat(sanitizedNote).doesNotContain("sk-secret1234567890abcd");
        assertThat(sanitizedNote).doesNotContain("13812345678");
        assertThat(sanitizedNote).doesNotContainIgnoringCase("SELECT * FROM biz_user");

        // 2. End-to-end L2 execution with toolDistillationEnabled=false
        DualModeStubChatModel model = new DualModeStubChatModel();
        WiredHarness harness = buildHarness(model, null);
        AgentGraphExecutionService.Execution exec = harness.service().executeSync(
                user(1001L, "STUDENT", null),
                AgentGraphRequest.forStudent("STUDY_PLAN", "巩固高速公路错题", 30, 1, 3));

        assertThat(exec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(exec.graphResult().orchestration().llmCallCount()).isEqualTo(1);
        assertThat(model.recordedPrompts()).hasSize(1);
        String promptText = fullText(model.recordedPrompts().get(0));
        // Aggressive HTML stripping & 180-code-point truncation are bypassed
        assertThat(promptText).contains("<div>");
        assertThat(promptText).doesNotContain("[truncated]");
        // Secret / PII / SQL redaction is STILL strictly enforced!
        assertThat(promptText).doesNotContain("sk-secret1234567890abcd");
        assertThat(promptText).doesNotContain("13812345678");
        assertThat(promptText).doesNotContainIgnoringCase("SELECT * FROM biz_user");
    }

    // ------------------------------------------------------------------
    // Knob 5: streamProgressEnabled = false -> SSE rejects 503, async run & 1s polling succeed
    // ------------------------------------------------------------------

    @Test
    void streamProgressDisabledRejectsSseWith503WhileAsyncRunAndPollingSucceed() throws Exception {
        properties.getGraph().setDeterministicFactsEnabled(true);
        properties.getGraph().setStreamProgressEnabled(false);

        SecurityUser student = user(1001L, "STUDENT", null);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(student, null, student.getAuthorities()));

        CompletableFuture<AiAgentRunDetail> completedDetail = new CompletableFuture<>();
        when(runService.isRunning(any(), anyLong())).thenReturn(true);
        doAnswer(inv -> {
            long runId = inv.getArgument(1);
            boolean degraded = inv.getArgument(4);
            String summary = inv.getArgument(5);
            String graphId = inv.getArgument(6);
            AgentOrchestration orch = inv.getArgument(7);
            List<AgentTrajectoryEvent> traj = inv.getArgument(8);
            LocalDateTime now = LocalDateTime.now();
            completedDetail.complete(new AiAgentRunDetail(
                    runId, "STUDENT_DRIVING", "学习计划", "SUCCEEDED", degraded,
                    NullNode.getInstance(), NullNode.getInstance(), List.of(), summary,
                    null, null, now, now, 12L, "## 每日题量\n...", graphId, orch, traj));
            return null;
        }).when(runService).complete(any(), anyLong(), any(), any(), anyBoolean(), any(), any(), any(), any());

        AgentRunEventHub eventHub = new AgentRunEventHub();
        DualModeStubChatModel model = new DualModeStubChatModel();
        WiredHarness harness = buildHarness(model, eventHub);
        AgentGraphAsyncExecutor asyncExecutor = new AgentGraphAsyncExecutor(
                harness.service(), properties, null, eventHub);
        try {
            // 1. Async submission succeeds normally
            AgentAsyncSubmission submission = asyncExecutor.submit(
                    student, AgentGraphRequest.forStudent("STUDY_PLAN", "巩固高速公路错题", 30, 1, 3));
            assertThat(submission.runId()).isPositive();

            // 2. SSE endpoint rejects cleanly with 503 fallback message and opens 0 connections
            AiAgentRunController controller = new AiAgentRunController(runService, properties, eventHub);
            assertThatThrownBy(() -> controller.events(submission.runId()))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> {
                        BusinessException biz = (BusinessException) ex;
                        assertThat(biz.getCode()).isEqualTo(503);
                        assertThat(biz.getMessage()).isEqualTo("实时进度流未开启，请使用轮询查看进度");
                    });
            assertThat(eventHub.activeConnectionCount()).isZero();

            // 3. Async task completes and 1s polling via detail() succeeds normally
            AiAgentRunDetail polled = completedDetail.get(10, TimeUnit.SECONDS);
            when(runService.detail(student, submission.runId())).thenReturn(polled);
            R<AiAgentRunDetail> pollResp = controller.detail(submission.runId());
            assertThat(pollResp.getCode()).isZero();
            assertThat(pollResp.getData()).isNotNull();
            assertThat(pollResp.getData().status()).isEqualTo("SUCCEEDED");
            assertThat(pollResp.getData().degraded()).isFalse();
        } finally {
            asyncExecutor.shutdown();
            eventHub.shutdown();
        }
    }

    // ------------------------------------------------------------------
    // Knob 6: modelTiering.enabled = true / false + strict no-provider-switch on failure (AC-04-10)
    // ------------------------------------------------------------------

    @Test
    void modelTieringEnabledRoutesRouterOnlyKeepsQualityModelForExpertAuthorAndNeverSwitchesProviderOnFailure() {
        // Part A: Policy invariant verification
        AgentModelTieringPolicy policy = new AgentModelTieringPolicy();
        ResolvedAgentModelConfig pinned = new ResolvedAgentModelConfig(
                AgentModelScope.COACH,
                AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com/compatible-mode",
                "qwen-plus",
                "sk-test-key",
                "fp-1234",
                "https://dashscope.aliyuncs.com",
                3,
                7,
                1,
                AgentModelConfigSource.ROLE);
        AiAgentProperties.Graph.ModelTiering tiering = new AiAgentProperties.Graph.ModelTiering();
        tiering.setEnabled(true);
        tiering.getRouterModels().put("COACH", "qwen-turbo");

        AgentModelTieringPolicy.TieringDecision routerDecision =
                policy.resolve(pinned, tiering, "COACH", AgentModelTieringPolicy.NodeRole.ROUTER);
        AgentModelTieringPolicy.TieringDecision expertDecision =
                policy.resolve(pinned, tiering, "COACH", AgentModelTieringPolicy.NodeRole.EXPERT);
        AgentModelTieringPolicy.TieringDecision authorDecision =
                policy.resolve(pinned, tiering, "COACH", AgentModelTieringPolicy.NodeRole.AUTHOR);

        assertThat(routerDecision.tiered()).isTrue();
        assertThat(routerDecision.effectiveModelName()).isEqualTo("qwen-turbo");
        assertThat(routerDecision.toEffectiveConfig().provider()).isEqualTo(pinned.provider());
        assertThat(routerDecision.toEffectiveConfig().baseUrl()).isEqualTo(pinned.baseUrl());
        assertThat(routerDecision.toEffectiveConfig().apiKey()).isEqualTo(pinned.apiKey());
        assertThat(routerDecision.toEffectiveConfig().globalRevision()).isEqualTo(pinned.globalRevision());
        assertThat(routerDecision.toEffectiveConfig().roleRevision()).isEqualTo(pinned.roleRevision());

        assertThat(expertDecision.tiered()).isFalse();
        assertThat(expertDecision.effectiveModelName()).isEqualTo("qwen-plus");
        assertThat(authorDecision.tiered()).isFalse();
        assertThat(authorDecision.effectiveModelName()).isEqualTo("qwen-plus");
        assertThat(policy.allowProviderSwitchOnFailure()).isFalse();

        // Part B: End-to-end runtime verification under Supervisor with modelTiering=true
        properties.getGraph().setDeterministicFactsEnabled(false);
        properties.getGraph().getModelTiering().setEnabled(true);
        properties.getGraph().getModelTiering().getRouterModels().put("COACH", "qwen-turbo");

        DualModeStubChatModel model = new DualModeStubChatModel();
        WiredHarness harness = buildHarness(model, null);
        AgentGraphExecutionService.Execution exec = harness.service().executeSync(
                user(2001L, "COACH", 11L),
                AgentGraphRequest.forRole("coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "带教风险", 30));

        assertThat(exec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        List<AgentTrajectoryEvent> routeEvents = exec.recorder().events().stream()
                .filter(e -> AgentTrajectoryEvent.ROUTE.equals(e.event()))
                .toList();
        List<AgentTrajectoryEvent> modelEvents = exec.recorder().events().stream()
                .filter(e -> AgentTrajectoryEvent.MODEL.equals(e.event()))
                .toList();
        assertThat(routeEvents).isNotEmpty()
                .allSatisfy(e -> assertThat(e.model()).isEqualTo("qwen-turbo"));
        assertThat(modelEvents).isNotEmpty()
                .allSatisfy(e -> assertThat(e.model()).isEqualTo(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL));
        // Verify the actual Prompt options dispatched to the single DashScope delegate
        assertThat(model.observedModelsForRouter()).isNotEmpty().containsOnly("qwen-turbo");
        assertThat(model.observedModelsForNonRouter()).isNotEmpty()
                .containsOnly(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);

        // Part C: On provider failure, NEVER switches to another provider — degrades cleanly on same provider
        AtomicInteger providerCalls = new AtomicInteger(0);
        ChatModel failingRouterProvider = new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                providerCalls.incrementAndGet();
                throw new AgentProviderFailureException("coach_teaching_graph",
                        "HTTP 503 upstream provider down");
            }

            @Override
            public ChatOptions getDefaultOptions() {
                return ChatOptions.builder().model("qwen-plus").build();
            }
        };
        WiredHarness failingHarness = buildHarness(failingRouterProvider, null);
        AgentGraphExecutionService.Execution degradedExec = failingHarness.service().executeSync(
                user(2001L, "COACH", 11L),
                AgentGraphRequest.forRole("coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "带教风险", 30));

        assertThat(providerCalls.get()).isGreaterThanOrEqualTo(1);
        assertThat(failingHarness.tracedChatModel().getProvider()).isEqualTo(AgentModelProvider.DASHSCOPE_NATIVE);
        assertThat(degradedExec.degraded()).isTrue();
        assertThat(degradedExec.roleResponse().delivery())
                .isNotBlank()
                .contains(AgentGraphResult.DEGRADE_LABEL);
    }

    @Test
    void modelTieringDisabledRestoresUniformQualityModelAcrossRouterExpertAndAuthor() {
        properties.getGraph().setDeterministicFactsEnabled(false);
        properties.getGraph().getModelTiering().setEnabled(false);
        properties.getGraph().getModelTiering().getRouterModels().put("COACH", "qwen-turbo");

        DualModeStubChatModel model = new DualModeStubChatModel();
        WiredHarness harness = buildHarness(model, null);
        AgentGraphExecutionService.Execution exec = harness.service().executeSync(
                user(2001L, "COACH", 11L),
                AgentGraphRequest.forRole("coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "带教风险", 30));

        assertThat(exec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        List<AgentTrajectoryEvent> routeEvents = exec.recorder().events().stream()
                .filter(e -> AgentTrajectoryEvent.ROUTE.equals(e.event()))
                .toList();
        List<AgentTrajectoryEvent> modelEvents = exec.recorder().events().stream()
                .filter(e -> AgentTrajectoryEvent.MODEL.equals(e.event()))
                .toList();
        assertThat(routeEvents).isNotEmpty()
                .allSatisfy(e -> assertThat(e.model()).isEqualTo(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL));
        assertThat(modelEvents).isNotEmpty()
                .allSatisfy(e -> assertThat(e.model()).isEqualTo(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL));
        assertThat(model.observedModelsForRouter())
                .isNotEmpty()
                .containsOnly(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);
    }

    // ------------------------------------------------------------------
    // Wiring helpers & fixtures
    // ------------------------------------------------------------------

    private record WiredHarness(
            AgentGraphExecutionService service,
            L2GraphExecutionPipeline l2PipelineSpy,
            TracedChatModel tracedChatModel) {
    }

    private WiredHarness buildHarness(ChatModel rawModel, AgentRunEventHub eventHub) {
        TracedChatModel traced = new TracedChatModel(
                rawModel, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL, AgentModelProvider.DASHSCOPE_NATIVE, null);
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
        StructuredAuthorRenderer renderer = new StructuredAuthorRenderer(
                new ObjectMapper(), new RoleAgentNarrativeVerifier());
        BusinessDashboardAssembler dashboardAssembler = new BusinessDashboardAssembler();
        L2GraphExecutionPipeline l2PipelineSpy = spy(new L2GraphExecutionPipeline(
                properties, l2Collector, l2Rag, projector, renderer, dashboardAssembler,
                resultAssembler, ragAssembler, (RagSearchService) null,
                new RoleAgentNarrativeVerifier(), new RoleAgentNarrativeTemplates(), eventHub));

        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("l2Pipeline", l2PipelineSpy);
        beanFactory.addBean("dashboardAssembler", dashboardAssembler);
        beanFactory.addBean("roleTools", roleTools);
        if (eventHub != null) {
            beanFactory.addBean("eventHub", eventHub);
        }

        AgentGraphExecutionService service = new AgentGraphExecutionService(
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
                beanFactory.getBeanProvider(TrajectoryStructuredLogger.class),
                beanFactory.getBeanProvider(L2GraphExecutionPipeline.class),
                beanFactory.getBeanProvider(BusinessDashboardAssembler.class),
                beanFactory.getBeanProvider(RoleAgentToolRegistry.class),
                beanFactory.getBeanProvider(AgentRunEventHub.class));

        return new WiredHarness(service, l2PipelineSpy, traced);
    }

    private DrivingAgentToolRegistry buildDrivingTools(String profileContent, String displayName) {
        Map<String, Integer> chapters = new LinkedHashMap<>();
        chapters.put("高速公路", 10);
        chapters.put("交通标志", 4);
        Map<String, Integer> types = new LinkedHashMap<>();
        types.put("单选题", 10);
        types.put("判断题", 4);
        return new DrivingAgentToolRegistry(List.of(
                drivingTool(StudentProfileTool.NAME, ctx ->
                        new StudentProfileTool.Result(true, profileContent, displayName)),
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

    private static long countEvents(AgentGraphExecutionService.Execution exec, String eventType) {
        return exec.recorder().events().stream()
                .filter(e -> eventType.equals(e.event()))
                .count();
    }

    private static String systemText(Prompt prompt) {
        return prompt.getInstructions().stream()
                .filter(SystemMessage.class::isInstance)
                .map(Message::getText)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse("");
    }

    private static String fullText(Prompt prompt) {
        return prompt.getInstructions().stream()
                .map(Message::getText)
                .filter(Objects::nonNull)
                .collect(Collectors.joining("\n"));
    }

    /**
     * 双模离线脚本模型：同时支持 L2 结构化 JSON、L2 Markdown 直出与旧 Supervisor 路由/专家/作者路径，
     * 并记录每次调用的 Prompt 与真实下发给 Provider 的模型名。
     */
    static final class DualModeStubChatModel implements ChatModel {

        private static final Pattern ALLOWED_TARGETS_PATTERN = Pattern.compile("Allowed targets:\\s*\\[([^\\]]+)\\]");

        private final List<Prompt> recordedPrompts = new CopyOnWriteArrayList<>();
        private final List<String> routerModels = new CopyOnWriteArrayList<>();
        private final List<String> nonRouterModels = new CopyOnWriteArrayList<>();

        List<Prompt> recordedPrompts() {
            return List.copyOf(recordedPrompts);
        }

        List<String> observedModelsForRouter() {
            return List.copyOf(routerModels);
        }

        List<String> observedModelsForNonRouter() {
            return List.copyOf(nonRouterModels);
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            recordedPrompts.add(prompt);
            String system = systemText(prompt);
            String full = fullText(prompt);
            String modelName = prompt.getOptions() == null ? "" : Objects.toString(prompt.getOptions().getModel(), "");

            if (full.contains("兼容格式化器")) {
                return resp("{}");
            }
            if (system.contains("Allowed targets:")) {
                routerModels.add(modelName);
                if (full.contains("final author is locked")) {
                    return resp("{\"agent\":\"FINISH\"}");
                }
                Matcher m = ALLOWED_TARGETS_PATTERN.matcher(system);
                List<String> targets = m.find()
                        ? List.of(m.group(1).split(",")).stream().map(String::trim).toList()
                        : List.of("FINISH");
                String authorTarget = targets.stream()
                        .filter(t -> t.endsWith("_author"))
                        .findFirst()
                        .orElse("FINISH");
                boolean hasExpertOutput = full.contains("专家证据摘要：");
                if (!hasExpertOutput) {
                    String firstExpert = targets.stream()
                            .filter(t -> !t.endsWith("_author") && !"FINISH".equals(t))
                            .findFirst()
                            .orElse(authorTarget);
                    return resp("{\"agent\":\"" + firstExpert + "\"}");
                }
                return resp("{\"agent\":\"" + authorTarget + "\"}");
            }

            nonRouterModels.add(modelName);

            if (system.contains("请严格只返回一个合法 JSON 对象") || system.contains("[输出结构 Schema]")) {
                return resp(structuredJsonFor(system));
            }
            if (!system.contains("最终作者")) {
                return resp("专家证据摘要：已完成只读事实汇总。");
            }
            return resp(markdownFor(system));
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(call(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return ChatOptions.builder().model(AgentGraphModelConfiguration.AGENT_GRAPH_MODEL).build();
        }

        private static String structuredJsonFor(String system) {
            if (system.contains("学员理论练习计划的最终作者")) {
                return """
                        {
                          "headline": "本次模拟平均分84分，优先复练高速公路10道错题",
                          "plainActions": ["先复练高速公路10道错题并核对错因"],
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
            if (system.contains("教练教学计划的最终作者")) {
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
            if (system.contains("驾校运营报告的最终作者")) {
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

        private static String markdownFor(String system) {
            if (system.contains("学员理论练习计划的最终作者")) {
                return """
                        ## 每日题量
                        本次分析范围内模拟考试共5次，平均分84分，最近一次86分，错题本累计14题。

                        ## 复习频次
                        复习频次保持常规节奏，按中等档位持续复练巩固。

                        ## 错题类型分布
                        单选题10题，判断题4题，需按错题本记录逐类核对。

                        ## 薄弱章节分布
                        薄弱章节集中在高速公路10题与交通标志4题，建议优先巩固。

                        ## 针对性练习动作
                        动作：围绕高速公路与单选题错题进行专项复练。目标：高速公路错题较多。完成标准：同类型题连续两次做对。

                        ## 每日练习建议
                        第一阶段：复练高速公路错题，时长档位：常规，完成标准：核对错因并做对。
                        第二阶段：回顾交通标志考点，时长档位：常规，完成标准：能说出关键判定规则。
                        第三阶段：完成综合模拟检验，时长档位：加长，完成标准：稳步巩固当前基础。

                        ## 下一步行动
                        1. 核对高速公路10道错题记录，确认错因归类。
                        2. 复练交通标志4道题目，观察错题数量变化并做好记录。
                        3. 记录最近模拟成绩86分的变化趋势，按常规节奏观察巩固。
                        """;
            }
            if (system.contains("教练教学计划的最终作者")) {
                return """
                        ## 本期教学重点
                        本次分析范围内重点关注学员甲，其最近模拟分55分、平均分58分。

                        ## 按优先级排序的学员分组建议
                        1. 学员甲（模拟6次、通过率50%）：建议人工复核近期模拟考试与训练记录。

                        ## 每个重点对应的训练动作
                        针对学员甲错题5条记录，开展理论复练与实操要点核对。

                        ## 复习节奏
                        按常规节奏观察学员甲后续模拟成绩变化。
                        """;
            }
            if (system.contains("驾校运营报告的最终作者")) {
                return """
                        ## 运营结论
                        已批准报名35人，教练陈明带教学员14名、待办预约12项。

                        ## 优先级问题清单
                        重点复核教练陈明负荷情况，依据教练负荷记录，建议动作：复核排班记录。

                        ## 数据覆盖范围
                        本次分析覆盖教练负荷与报名状态聚合记录。
                        """;
            }
            return """
                    ## 治理结论
                    平台已批准报名35条、待处理12条。

                    ## 风险分级
                    中风险：待处理12条，需关注流转进度。

                    ## 证据来源
                    指标全部来自平台聚合报名状态记录。

                    ## 建议处置
                    需人工复核待处理12条记录的审核进度。

                    ## 数据覆盖范围
                    本次分析覆盖平台聚合报名统计，不含个人明细。

                    ## AI 治理检查中与本次编排自身相关的观察
                    本次编排仅基于只读聚合事实生成报告，未涉及写操作。
                    """;
        }

        private static ChatResponse resp(String text) {
            return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
        }
    }
}
