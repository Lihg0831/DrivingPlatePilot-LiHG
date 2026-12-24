package com.jiakao.ydt.agent.graph.l2;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.assembly.AggregateLabelCatalog;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardAssembler;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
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
import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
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
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.io.ClassPathResource;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 管理员 Agent 零误杀防降级与高可读全中文兜底专项回归测试。
 */
class AdminAgentZeroDegradationTest {

    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 23, 21, 20, 0);

    private AiAgentProperties properties;
    private AiAgentRunService runService;
    private AgentScopeResolver scopeResolver;
    private RagContextAssembler ragAssembler;

    @BeforeEach
    void setUp() {
        properties = new AiAgentProperties();
        properties.setEnabled(true);
        properties.getRoleAgents().setEnabled(true);
        properties.getRoleAgents().setAdminEnabled(true);
        properties.getGraph().setDeterministicFactsEnabled(true);
        properties.getGraph().setStructuredAuthorEnabled(true);

        runService = mock(AiAgentRunService.class);
        when(runService.start(any(), any(), any(), any(), anyLong())).thenReturn(601L);
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any())).thenReturn(601L);
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any(), any())).thenReturn(601L);

        scopeResolver = mock(AgentScopeResolver.class);
        when(scopeResolver.resolve(any())).thenAnswer(invocation -> {
            SecurityUser u = invocation.getArgument(0);
            return new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, u.getId(), "平台聚合数据（不含个人明细）");
        });

        AiRagProperties aiRag = new AiRagProperties();
        aiRag.setEnabled(false);
        ragAssembler = new RagContextAssembler(aiRag, new RagProperties(), mock(RagSearchService.class));
    }

    @Test
    void adminReportCitingAggregateCountCategoryCountAndMultiDomainStatusesCompletesInOneCallWithoutDegradation() {
        // Reproduces live run #499: 17 aggregate rows across 12 categories, enrollment_non_approved_total=23 vs exam_status=FAILED/REJECTED
        List<RoleAgentFactRows.AggregateRow> rows = realisticAdminAggregates();
        String realisticAdminJson = """
                {
                  "headline": "报名总数 37 条，待处理 17 条需优先人工复核",
                  "plainActions": [
                    "人工复核报名状态待处理 17 条与已拒绝 6 条的审批积压",
                    "持续观察 AI 降级 7 条的运行诊断记录"
                  ],
                  "sections": [
                    {"key": "governance_conclusion", "title": "治理结论", "markdown": "- 平台在营驾校数量共 8 条（入驻状态正常），报名总数 37 条（已批准 14 条、报名未通过 23 条）。\\n- 练车预约已完成 135 条、已取消 33 条；考场报考已通过 20 条、未通过 3 条。\\n- AI 调用总量 23 条（已完成 16 条、已降级 7 条、失败 0 条）。"},
                    {"key": "risk_levels", "title": "风险分级", "markdown": "1. **高风险**：未绑定教练学员 4 条，长期未更新报名总数 5 条（滞留判定阈值为 90 天）。\\n2. **中风险**：报名待处理 17 条、已拒绝 6 条；AI 降级总量 7 条（降级率 30.43%）。\\n3. **低风险**：知识库索引状态已建立索引 2 条，未绑定驾校学员 0 条。"},
                    {"key": "evidence_sources", "title": "证据来源", "markdown": "- 报名与流转依据：报名总数 37 条、报名审批通过率 37.84%、报名未通过总量 23 条。\\n- 数据质量与 AI 依据：未绑定教练学员 4 条、AI 调用总量 23 条、AI 失败率 0.00%。"},
                    {"key": "recommended_handling", "title": "建议处置", "markdown": "1. 人工复核待处理 17 条报名记录与长期未更新报名总数 5 条的审核流转情况。\\n2. 核对未绑定教练学员 4 条的驾校归属与带教绑定记录。\\n3. 结合运行诊断台排查 7 条 AI 降级调用的耗时与校验记录。"},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "本次分析共覆盖 24 条平台聚合统计记录、涵盖 19 类业务指标维度，统计窗口为近 30 天，不含任何个人隐私明细。"},
                    {"key": "ai_orchestration_notes", "title": "AI 治理检查中与本次编排自身相关的观察", "markdown": "本次采用 L2 确定性取证与 1 轮结构化作者合成 6 个治理章节，聚焦 3 类风险分层，全程仅执行只读聚合核查。"}
                  ]
                }
                """;

        AgentGraphExecutionService service = buildAdminService(rows, List.of(realisticAdminJson));
        AgentGraphExecutionService.Execution exec = service.executeSync(
                adminUser(),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "", 30));

        assertThat(exec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(exec.degraded()).isFalse();
        assertThat(exec.roleResponse().degraded()).isFalse();
        assertThat(exec.graphResult().orchestration().llmCallCount()).isEqualTo(1);
        assertThat(exec.roleResponse().delivery())
                .doesNotContain("[降级]")
                .contains("## 治理结论", "覆盖 24 条平台聚合统计记录");
    }

    @Test
    void aggregateCatalogPreservesSafeNumbersAndAdminMetricCardsAvoidRedundantFailureSuffix() {
        assertThat(AggregateLabelCatalog.safeValue("90")).isEqualTo("90");
        assertThat(AggregateLabelCatalog.safeValue("30.43%")).isEqualTo("30.43%");
        assertThat(AggregateLabelCatalog.safeValue("13800138000")).isEqualTo("异常状态");

        RoleAgentFactBundle bundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(), realisticAdminAggregates(), List.of(), List.of(), List.of(), AS_OF);
        RoleAgentResultAssembler resultAssembler = new RoleAgentResultAssembler();
        var baseline = resultAssembler.assemble(
                602L,
                new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, 1L, "平台聚合数据"),
                RoleAgentAnalysisType.PLATFORM_PULSE,
                bundle,
                List.of());
        BusinessDashboardView view = new BusinessDashboardAssembler().assembleRole(
                RoleAgentType.ADMIN_GOVERNANCE, RoleAgentAnalysisType.PLATFORM_PULSE,
                bundle, baseline, "", List.of());

        assertThat(view.metricCards())
                .extracting(BusinessDashboardView.MetricCard::label)
                .doesNotContain("AI 失败总量·失败", "AI 降级总量·已降级")
                .contains("AI 失败总量");
    }

    @Test
    void adminFallbackProducesReadableStructuredChineseReportWithoutGenericAbnormalGibberish() {
        List<RoleAgentFactRows.AggregateRow> rows = realisticAdminAggregates();
        RoleAgentFactBundle bundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(), rows, List.of(), List.of(), List.of(), AS_OF);

        String summary = new RoleAgentNarrativeTemplates().summary(RoleAgentAnalysisType.PLATFORM_PULSE, bundle);
        assertThat(summary)
                .doesNotContain("平台聚合事项为异常状态")
                .contains("驾校数量", "报名总数");

        // Force provider/JSON failure twice -> fallback markdown must still be crystal-clear Chinese across all 6 sections
        AgentGraphExecutionService service = buildAdminService(rows, List.of("{broken", "{still-broken"));
        AgentGraphExecutionService.Execution exec = service.executeSync(
                adminUser(),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "", 30));

        String delivery = exec.roleResponse().delivery();
        assertThat(delivery)
                .contains("## 治理结论", "## 风险分级", "## 证据来源", "## 建议处置", "## 数据覆盖范围",
                        "## AI 治理检查中与本次编排自身相关的观察")
                .contains("报名总数", "预约状态：已完成", "AI 调用总量")
                .doesNotContain("平台聚合事项为异常状态")
                .doesNotContain("本次分析已基于服务端只读事实降级汇总，建议人工复核对应业务记录并持续观察。");
    }

    private List<RoleAgentFactRows.AggregateRow> realisticAdminAggregates() {
        return List.of(
                new RoleAgentFactRows.AggregateRow("school_count", "ALL", 8, AS_OF),
                new RoleAgentFactRows.AggregateRow("school_onboarding", "1", 8, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 37, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_non_approved_total", "ALL", 23, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_approval_rate", "37.84%", 37, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 14, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 17, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_status", "REJECTED", 6, AS_OF),
                new RoleAgentFactRows.AggregateRow("appointment_status", "COMPLETED", 135, AS_OF),
                new RoleAgentFactRows.AggregateRow("appointment_status", "CANCELLED", 33, AS_OF),
                new RoleAgentFactRows.AggregateRow("exam_status", "PASSED", 20, AS_OF),
                new RoleAgentFactRows.AggregateRow("exam_status", "FAILED", 3, AS_OF),
                new RoleAgentFactRows.AggregateRow("student_without_school", "MISSING", 0, AS_OF),
                new RoleAgentFactRows.AggregateRow("student_without_coach", "MISSING", 4, AS_OF),
                new RoleAgentFactRows.AggregateRow("stale_enrollment_total", "ALL", 5, AS_OF),
                new RoleAgentFactRows.AggregateRow("stale_threshold_days", "90", 90, AS_OF),
                new RoleAgentFactRows.AggregateRow("rag_index_status", "INDEXED", 2, AS_OF),
                new RoleAgentFactRows.AggregateRow("ai_request_total", "ALL", 23, AS_OF),
                new RoleAgentFactRows.AggregateRow("ai_failure_total", "失败", 0, AS_OF),
                new RoleAgentFactRows.AggregateRow("ai_degraded_total", "DEGRADED", 7, AS_OF),
                new RoleAgentFactRows.AggregateRow("ai_failure_rate", "0.00%", 23, AS_OF),
                new RoleAgentFactRows.AggregateRow("ai_degraded_rate", "30.43%", 23, AS_OF),
                new RoleAgentFactRows.AggregateRow("ai_request_status", "SUCCEEDED", 16, AS_OF),
                new RoleAgentFactRows.AggregateRow("ai_request_status", "DEGRADED", 7, AS_OF)
        ).subList(0, 24);
    }

    private AgentGraphExecutionService buildAdminService(
            List<RoleAgentFactRows.AggregateRow> adminRows,
            List<String> scriptedReplies) {
        Deque<String> queue = new ArrayDeque<>(scriptedReplies);
        ChatModel rawModel = new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                String out = queue.isEmpty() ? "" : queue.pollFirst();
                return new ChatResponse(List.of(new Generation(new AssistantMessage(out))));
            }
        };
        TracedChatModel traced = new TracedChatModel(rawModel, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);

        DrivingAgentToolRegistry drivingTools = new DrivingAgentToolRegistry(List.of());
        Map<String, RoleAgentType> owners = new LinkedHashMap<>();
        for (RoleAgentAnalysisType type : RoleAgentAnalysisType.values()) {
            owners.putIfAbsent(type.factToolName(), type.roleAgentType());
            type.fixedToolNames().forEach(name -> owners.putIfAbsent(name, type.roleAgentType()));
        }
        RoleAgentToolRegistry roleTools = new RoleAgentToolRegistry(
                owners.entrySet().stream()
                        .<RoleAgentTool>map(e -> new RoleAgentTool() {
                            @Override
                            public String name() {
                                return e.getKey();
                            }

                            @Override
                            public RoleAgentType owner() {
                                return e.getValue();
                            }

                            @Override
                            public RoleAgentFactBundle execute(RoleAgentToolContext context) {
                                // Return rows only on primary fact tool so merged bundle has exact realistic rows
                                if ("ADMIN_FACTS".equals(e.getKey())) {
                                    return new RoleAgentFactBundle(
                                            context.analysisType(),
                                            List.of(), List.of(), adminRows, List.of(), List.of(), List.of(), AS_OF);
                                }
                                return new RoleAgentFactBundle(
                                        context.analysisType(),
                                        List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), AS_OF);
                            }
                        })
                        .toList());

        GraphToolCallbackFactory callbackFactory = new GraphToolCallbackFactory(drivingTools, roleTools, new ObjectMapper());
        AgentGraphRegistry registry = new AgentGraphRegistry(
                new AgentGraphConfigurationLoader(new ClassPathResource("agent-graphs.yml")),
                new AgentGraphConfigurationValidator(
                        java.util.Set.of(
                                com.jiakao.ydt.agent.tool.StudentProfileTool.NAME,
                                com.jiakao.ydt.agent.tool.MockExamStatsTool.NAME,
                                com.jiakao.ydt.agent.tool.WrongBookTool.NAME,
                                com.jiakao.ydt.agent.tool.DrivingKnowledgeTool.NAME),
                        roleTools.names(),
                        AgentGraphConfigurationValidator.featureFlags(properties)),
                traced,
                new StudentAgentScopeResolver(),
                scopeResolver,
                callbackFactory,
                properties.getGraph());

        RoleAgentResultAssembler resultAssembler = new RoleAgentResultAssembler();
        DeterministicFactCollector collector = new DeterministicFactCollector(properties, resultAssembler);
        ConditionalKnowledgeSearchNode ragNode = new ConditionalKnowledgeSearchNode();
        ToolResultProjector projector = new ToolResultProjector(properties);
        StructuredAuthorRenderer renderer = new StructuredAuthorRenderer(new ObjectMapper(), new RoleAgentNarrativeVerifier());
        BusinessDashboardAssembler dashboardAssembler = new BusinessDashboardAssembler();
        L2GraphExecutionPipeline l2Pipeline = new L2GraphExecutionPipeline(
                properties, collector, ragNode, projector, renderer, dashboardAssembler,
                resultAssembler, ragAssembler, (RagSearchService) null,
                new RoleAgentNarrativeVerifier(), new RoleAgentNarrativeTemplates(), null);

        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("l2Pipeline", l2Pipeline);
        beanFactory.addBean("dashboardAssembler", dashboardAssembler);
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

    private static SecurityUser adminUser() {
        return new SecurityUser(1L, "admin", "", "ADMIN", null, true);
    }
}
