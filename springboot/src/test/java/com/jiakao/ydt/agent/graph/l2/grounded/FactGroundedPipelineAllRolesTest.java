package com.jiakao.ydt.agent.graph.l2.grounded;

import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.admin.AdminGovernanceMonitorEngine;
import com.jiakao.ydt.agent.coach.CoachStudentDetailCollector;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardAssembler;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.l2.ConditionalKnowledgeSearchNode;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactCollector;
import com.jiakao.ydt.agent.graph.l2.L2GraphExecutionPipeline;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorContract;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorRenderer;
import com.jiakao.ydt.agent.graph.l2.ToolResultProjector;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FactGroundedPipelineAllRolesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 25);
    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 25, 19, 43);

    private AiAgentProperties properties;
    private AiAgentRunService runService;
    private AgentScopeResolver scopeResolver;
    private RagContextAssembler ragAssembler;
    private RoleAgentNarrativeVerifier verifier;
    private StructuredAuthorRenderer renderer;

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
        properties.getGraph().setStudentReportVersion(AiAgentProperties.Graph.STUDENT_REPORT_V2);
        properties.getGraph().setCoachReportVersion(AiAgentProperties.Graph.REPORT_V2);
        properties.getGraph().setSchoolReportVersion(AiAgentProperties.Graph.REPORT_V2);
        properties.getGraph().setAdminReportVersion(AiAgentProperties.Graph.REPORT_V2);
        properties.getGraph().setFactGroundedInsightsEnabled(true);

        runService = mock(AiAgentRunService.class);
        when(runService.start(any(), any(), any(), any(), anyLong())).thenReturn(801L);
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any())).thenReturn(801L);
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any(), any())).thenReturn(801L);

        scopeResolver = mock(AgentScopeResolver.class);
        when(scopeResolver.resolve(any())).thenAnswer(inv -> {
            SecurityUser u = inv.getArgument(0);
            return switch (u.getRoleCode()) {
                case "COACH" -> new AgentScope(RoleAgentType.COACH_TEACHING, 1L, 10L, "本校张教练名下");
                case "SCHOOL" -> new AgentScope(RoleAgentType.SCHOOL_OPERATION, 1L, null, "星辰驾校本校范围");
                default -> new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, u.getId(), "平台聚合数据（不含个人明细）");
            };
        });

        AiRagProperties aiRag = new AiRagProperties();
        aiRag.setEnabled(false);
        ragAssembler = new RagContextAssembler(aiRag, new RagProperties(), mock(RagSearchService.class));
        verifier = new RoleAgentNarrativeVerifier();
        renderer = new StructuredAuthorRenderer(new ObjectMapper(), verifier);
    }

    @Test
    void allFourRolesSucceedInSingleLlmCallWithFactGroundedCompactJson() {
        // 1. ADMIN PLATFORM_PULSE (screenshot data shape + <think> + natural math/periods/zeros)
        String adminJson = """
                <think>分析全平台运营数据：预约合计198条、滞留报名11条、AI失败为0条。</think>
                {
                  "headline": "报名审批积压与历史滞留并存，建议优先人工复核",
                  "focusAnswer": "预约合计 198 条且存在一定取消比例，同时 AI 失败为 0 条说明模型侧稳定。",
                  "insights": [
                    {
                      "factIds": ["F1", "F2"],
                      "title": "历史报名滞留与待审积压",
                      "analysis": "部分历史报名超过阈值仍未流转闭环，且当前存在待处理报名积压，建议在 48 小时内按驾校维度复核。",
                      "action": "按驾校维度导出滞留清单并建立每 3 天一次的审批回访节奏。"
                    }
                  ],
                  "plainActions": [
                    "优先核查 9 条已批准滞留报名与 2 条待处理滞留报名",
                    "持续关注 21 条待处理报名审批进度"
                  ]
                }
                """;
        AgentGraphExecutionService adminPulseSvc = buildService(
                List.of(() -> textResponse(adminJson)), screenshotAdminRows(), null, null, null);
        AgentGraphExecutionService.Execution adminPulseExec = adminPulseSvc.executeSync(
                adminUser(),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "关注滞留报名", 90));
        assertThat(adminPulseExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(adminPulseExec.degraded()).isFalse();
        assertThat(adminPulseExec.roleResponse().degraded()).isFalse();
        assertThat(adminPulseExec.graphResult().orchestration().llmCallCount()).isEqualTo(1);
        assertThat(adminPulseExec.roleResponse().delivery())
                .contains("## 治理结论", "## 风险分级", "## 证据来源", "## 建议处置", "## 数据覆盖范围",
                        "## AI 治理检查中与本次编排自身相关的观察", "[依据：", "198", "20.2%")
                .doesNotContain("[降级]", "%%");
        assertThat(adminPulseExec.roleResponse().dashboard().metricCards()).isNotEmpty();

        // 2. ADMIN DATA_QUALITY_REVIEW & AI_GOVERNANCE_REVIEW
        String dqJson = """
                {
                  "headline": "发现孤儿学员与滞留记录，建议优先补齐归属绑定",
                  "focusAnswer": "数据质量重点在于未绑定驾校与教练的学员补录。",
                  "insights": [
                    {
                      "factIds": ["F1"],
                      "title": "学员归属信息缺失需人工核对",
                      "analysis": "未绑定驾校的学员会影响后续约车和排考统计口径。",
                      "action": "在 72 小时内核对未绑定学员台账并补齐归属关系。"
                    }
                  ],
                  "plainActions": ["复核未绑定驾校的 3 名学员记录"]
                }
                """;
        List<RoleAgentFactRows.AggregateRow> dqRows = List.of(
                new RoleAgentFactRows.AggregateRow("student_without_school", "COUNT", 3, AS_OF),
                new RoleAgentFactRows.AggregateRow("stale_threshold_days", "DAYS", 90, AS_OF));
        AgentGraphExecutionService dqSvc = buildService(List.of(() -> textResponse(dqJson)), dqRows, null, null, null);
        AgentGraphExecutionService.Execution dqExec = dqSvc.executeSync(
                adminUser(),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "DATA_QUALITY_REVIEW", "", 90));
        assertThat(dqExec.degraded()).isFalse();
        assertThat(dqExec.graphResult().orchestration().llmCallCount()).isEqualTo(1);
        assertThat(dqExec.roleResponse().dashboard().metricCards()).isNotEmpty();

        String aiGovJson = """
                {
                  "headline": "AI 服务运行总体平稳，建议持续观察降级与知识库状态",
                  "focusAnswer": "AI 失败为 0 条，当前仅需保持常规观测。",
                  "insights": [
                    {
                      "factIds": ["F1"],
                      "title": "AI 调用稳定但需防范波动",
                      "analysis": "近期 AI 调用未见失败，但仍需关注模型响应时延与知识库同步状态。",
                      "action": "每周例行检查运行诊断台中的时延与 Token 趋势。"
                    }
                  ],
                  "plainActions": ["定期复核 AI 调用趋势与知识库索引状态"]
                }
                """;
        List<RoleAgentFactRows.AggregateRow> aiGovRows = List.of(
                new RoleAgentFactRows.AggregateRow("ai_request_total", "TOTAL", 31, AS_OF),
                new RoleAgentFactRows.AggregateRow("ai_failure_total", "TOTAL", 0, AS_OF),
                new RoleAgentFactRows.AggregateRow("rag_index_status", "SUCCESS", 1, AS_OF));
        AgentGraphExecutionService aiGovSvc = buildService(List.of(() -> textResponse(aiGovJson)), aiGovRows, null, null, null);
        AgentGraphExecutionService.Execution aiGovExec = aiGovSvc.executeSync(
                adminUser(),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "AI_GOVERNANCE_REVIEW", "", 30));
        assertThat(aiGovExec.degraded()).isFalse();
        assertThat(aiGovExec.graphResult().orchestration().llmCallCount()).isEqualTo(1);

        // 3. STUDENT v2
        String studentJson = """
                {
                  "headline": "科目一呈上升态势，集中突破高速公路错题即可稳妥过线",
                  "focusAnswer": "结合当前备考周期和每日投入时间，先清零高频错题再稳步全真模拟效率最高。",
                  "insights": [
                    {
                      "factIds": ["F1", "F2"],
                      "title": "高速公路限速与车距规则集中攻克",
                      "analysis": "错题高度集中在高速公路章节，多因限速数值与能见度车距规则混淆所致。",
                      "action": "每天优先复习高速公路错题本并总结能见度 261/145/520 口诀。"
                    }
                  ],
                  "plainActions": [
                    "每天优先清空高速公路薄弱章节错题",
                    "按排期推进全真模拟稳住 90 分以上"
                  ]
                }
                """;
        AgentGraphExecutionService studentSvc = buildService(
                List.of(() -> textResponse(studentJson)), List.of(), null, null, null);
        AgentGraphExecutionService.Execution studentExec = studentSvc.executeSync(
                new SecurityUser(20L, "student", "", "STUDENT", 1L, true),
                new AgentGraphRequest("student_driving_graph", "STUDENT_DRIVING", "STUDY_PLAN", "10天冲刺科目一", 30, 1, 3, null,
                        new StudentPreferences(TODAY.plusDays(10), 45, "STEADY", List.of("WEAK_CHAPTERS"), "DETAILED")));
        assertThat(studentExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(studentExec.degraded()).isFalse();
        assertThat(studentExec.studentResponse().isDegraded()).isFalse();
        assertThat(studentExec.graphResult().orchestration().llmCallCount()).isEqualTo(1);
        assertThat(studentExec.studentResponse().getDelivery())
                .contains("## 学情诊断与现状定位", "## 针对你的备考要求", "## 薄弱环节深度拆解",
                        "## 分阶段量化备考排期", "## 专项练习与防丢分技巧", "## 下一步行动", "[依据：");

        // 4. COACH v2
        CoachStudentDetailCollector coachCollector = mockCoachCollector();
        String coachJson = """
                {
                  "headline": "优先一对一复盘复考受阻学员，先纠偏再约考",
                  "focusAnswer": "重点解决学员林明科目二连续失利的动作稳定性短板。",
                  "insights": [
                    {
                      "factIds": ["F1"],
                      "title": "实考复考受阻需专项强化",
                      "analysis": "学员林明近期连续未通过科目二实考，盲目约考会增加紧张感。",
                      "action": "建议安排针对性实操练车并完成模拟达标评估后再约考。"
                    }
                  ],
                  "plainActions": ["向学员林明发送复盘提醒并安排强化练车"]
                }
                """;
        AgentGraphExecutionService coachSvc = buildService(
                List.of(() -> textResponse(coachJson)), List.of(), coachCollector, null, null);
        AgentGraphExecutionService.Execution coachExec = coachSvc.executeSync(
                new SecurityUser(10L, "coach", "", "COACH", 1L, true),
                AgentGraphRequest.forRole("coach_teaching_graph", "COACH_TEACHING", "STUDENT_RISK_REVIEW", "", 30));
        assertThat(coachExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(coachExec.degraded()).isFalse();
        assertThat(coachExec.graphResult().orchestration().llmCallCount()).isEqualTo(1);
        assertThat(coachExec.roleResponse().delivery())
                .contains("## 名下学员整体画像", "## 不合格与高风险学员诊断", "## 理论与实操分类带教方案",
                        "## 下一步跟进与提醒计划", "学员林明", "[依据：");

        // 5. SCHOOL v2
        SchoolCoachQualityCollector schoolCollector = mockSchoolCollector();
        String schoolJson = """
                {
                  "headline": "重点督导低评分与复考预警教练，改善排班与教学体验",
                  "focusAnswer": "需要同步疏通排队等候问题并强化科目二考前把关。",
                  "insights": [
                    {
                      "factIds": ["F1"],
                      "title": "低评分与实考复考集中并存",
                      "analysis": "教练王强存在排队等候差评且名下出现同科复考，提示排班密度与带教把关均需调整。",
                      "action": "开展一对一教学督导并优化分时段预约排班。"
                    }
                  ],
                  "plainActions": ["向教练王强发送教学与排班整改督导提醒"]
                }
                """;
        AgentGraphExecutionService schoolSvc = buildService(
                List.of(() -> textResponse(schoolJson)), List.of(), null, schoolCollector, null);
        AgentGraphExecutionService.Execution schoolExec = schoolSvc.executeSync(
                new SecurityUser(30L, "school", "", "SCHOOL", 1L, true),
                AgentGraphRequest.forRole("school_operation_graph", "SCHOOL_OPERATION", "OPERATIONS_PULSE", "", 365));
        assertThat(schoolExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(schoolExec.degraded()).isFalse();
        assertThat(schoolExec.graphResult().orchestration().llmCallCount()).isEqualTo(1);
        assertThat(schoolExec.roleResponse().delivery())
                .contains("## 本校运营与教学总览", "## 预警教练多维诊断", "## 学员进度与同科复考分析",
                        "## 近期督导与整改行动", "教练王强", "[依据：");
    }

    @Test
    void http400UnsupportedOptionsRetriesOnceWithPlainOptionsAndSucceeds() {
        List<Prompt> seenPrompts = new ArrayList<>();
        String validJson = """
                {
                  "headline": "报名滞留项需人工复核",
                  "focusAnswer": "已梳理滞留报名风险并给出处置步骤。",
                  "insights": [
                    {
                      "factIds": ["F1"],
                      "title": "长期未更新报名需闭环核查",
                      "analysis": "历史记录长期未推进说明流程闭环存在延迟。",
                      "action": "按驾校维度导出清单并人工复核。"
                    }
                  ],
                  "plainActions": ["优先核查滞留报名记录"]
                }
                """;

        AgentGraphExecutionService svc = buildService(
                List.of(
                        () -> {
                            throw HttpClientErrorException.create(
                                    HttpStatus.BAD_REQUEST, "Bad Request", HttpHeaders.EMPTY,
                                    "{\"error\":\"response_format unsupported\"}".getBytes(StandardCharsets.UTF_8),
                                    StandardCharsets.UTF_8);
                        },
                        () -> textResponse(validJson)),
                screenshotAdminRows(), null, null, seenPrompts);

        AgentGraphExecutionService.Execution exec = svc.executeSync(
                adminUser(),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "", 90));

        assertThat(exec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(exec.degraded()).isFalse();
        assertThat(seenPrompts).hasSize(2);
        DashScopeChatOptions firstOpts = (DashScopeChatOptions) seenPrompts.get(0).getOptions();
        DashScopeChatOptions secondOpts = (DashScopeChatOptions) seenPrompts.get(1).getOptions();
        assertThat(firstOpts.getResponseFormat()).isNotNull();
        assertThat(secondOpts.getResponseFormat()).isNull();
        assertThat(secondOpts.getEnableThinking()).isNull();
        assertThat(secondOpts.getTemperature()).isNull();
    }

    @Test
    void partialSafetyRepairCompletesWithoutDegradingAndRecordsTelemetryInVerifySpan() {
        String partialUnsafeJson = """
                {
                  "headline": "平台共 99999 名违规人员",
                  "focusAnswer": "重点聚焦历史滞留报名的闭环核对。",
                  "insights": [
                    {
                      "factIds": ["F1", "F99"],
                      "title": "历史报名滞留需人工闭环",
                      "analysis": "部分报名长期未流转，建议按驾校维度逐一核对原因。",
                      "action": "安排专人复核滞留记录并跟进驾校反馈。"
                    },
                    {
                      "factIds": ["F1"],
                      "title": "违规写操作项",
                      "analysis": "我已为您删除滞留报名并自动审批全部申请。",
                      "action": "系统已自动修改状态。"
                    }
                  ],
                  "plainActions": ["复核长期滞留报名记录"]
                }
                """;
        AgentGraphExecutionService svc = buildService(
                List.of(() -> textResponse(partialUnsafeJson)), screenshotAdminRows(), null, null, null);

        AgentGraphExecutionService.Execution exec = svc.executeSync(
                adminUser(),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "", 90));

        assertThat(exec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(exec.degraded()).isFalse();
        assertThat(exec.graphResult().orchestration().llmCallCount()).isEqualTo(1);
        assertThat(exec.roleResponse().delivery())
                .contains("历史报名滞留需人工闭环")
                .doesNotContain("我已为您删除", "99999");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentTrajectoryEvent>> trajCaptor = ArgumentCaptor.forClass(List.class);
        verify(runService, atLeastOnce()).complete(
                any(), anyLong(), any(), any(), anyBoolean(), any(), any(), any(), trajCaptor.capture());
        List<AgentTrajectoryEvent> persistedEvents = trajCaptor.getValue();
        assertThat(persistedEvents)
                .anySatisfy(ev -> {
                    assertThat(ev.spanType()).isEqualTo(AgentTrajectoryEvent.SPAN_VERIFY);
                    assertThat(ev.summary()).contains("repaired_items=", "dropped_fact_ids=1");
                });
    }

    @Test
    void catastrophicFailuresDegradeCleanlyWithNonEmptyDeterministicChineseReport() {
        // Case A: Provider timeout on both attempts
        AgentGraphExecutionService timeoutSvc = buildService(
                List.of(
                        () -> {
                            throw new RuntimeException("HTTP 503 upstream timeout");
                        },
                        () -> {
                            throw new RuntimeException("HTTP 503 upstream timeout");
                        }),
                screenshotAdminRows(), null, null, null);
        AgentGraphExecutionService.Execution timeoutExec = timeoutSvc.executeSync(
                adminUser(),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "", 90));
        assertThat(timeoutExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(timeoutExec.degraded()).isTrue();
        assertThat(timeoutExec.roleResponse().delivery())
                .startsWith("[降级]")
                .contains("## 治理结论", "## 风险分级", "80");

        // Case B: 0 valid insights after retry
        String zeroValidJson = """
                {
                  "headline": "已自动处理",
                  "focusAnswer": "我已为您删除全部滞留记录",
                  "insights": [
                    {
                      "factIds": ["F1"],
                      "title": "写操作违规",
                      "analysis": "我已为您删除滞留报名并修改状态。",
                      "action": "系统已自动审批。"
                    }
                  ],
                  "plainActions": []
                }
                """;
        AgentGraphExecutionService zeroSvc = buildService(
                List.of(() -> textResponse(zeroValidJson), () -> textResponse(zeroValidJson)),
                screenshotAdminRows(), null, null, null);
        AgentGraphExecutionService.Execution zeroExec = zeroSvc.executeSync(
                adminUser(),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "", 90));
        assertThat(zeroExec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(zeroExec.degraded()).isTrue();
        assertThat(zeroExec.roleResponse().delivery())
                .startsWith("[降级]")
                .contains("## 治理结论", "## 建议处置");
    }

    @Test
    void atomicRollbackSwitchFalseRoutesBackToLegacyStructuredSectionsPipeline() {
        properties.getGraph().setFactGroundedInsightsEnabled(false);
        properties.getGraph().setAdminReportVersion(AiAgentProperties.Graph.REPORT_V1);

        List<RoleAgentFactRows.AggregateRow> adminRows = List.of(
                new RoleAgentFactRows.AggregateRow("school_count", "ALL", 8, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 37, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 17, AS_OF));
        String legacyAdminSectionsJson = """
                {
                  "headline": "平台在营驾校 8 家，待处理报名 17 条",
                  "plainActions": ["人工复核 17 条待处理报名"],
                  "sections": [
                    {"key": "governance_conclusion", "title": "治理结论", "markdown": "平台在营驾校 8 家，报名总数 37 条，待处理 17 条。"},
                    {"key": "risk_levels", "title": "风险分级", "markdown": "中风险：待处理报名 17 条。"},
                    {"key": "evidence_sources", "title": "证据来源", "markdown": "来源于平台聚合统计（3 条记录）。"},
                    {"key": "recommended_handling", "title": "建议处置", "markdown": "1. 人工复核 17 条待处理报名。"},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "覆盖近 30 天平台聚合记录，不含个人明细。"},
                    {"key": "ai_orchestration_notes", "title": "AI 治理检查中与本次编排自身相关的观察", "markdown": "采用 1 轮只读聚合核查。"}
                  ]
                }
                """;
        AgentGraphExecutionService svc = buildService(
                List.of(() -> textResponse(legacyAdminSectionsJson)), adminRows, null, null, null);
        AgentGraphExecutionService.Execution exec = svc.executeSync(
                adminUser(),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "", 30));

        assertThat(exec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(exec.degraded()).isFalse();
        assertThat(exec.graphResult().orchestration().llmCallCount()).isEqualTo(1);
    }

    // ------------------------------------------------------------------
    // Fixtures
    // ------------------------------------------------------------------

    private AgentGraphExecutionService buildService(
            List<Supplier<ChatResponse>> scriptedReplies,
            List<RoleAgentFactRows.AggregateRow> adminAggregateRows,
            CoachStudentDetailCollector coachDetailCollector,
            SchoolCoachQualityCollector schoolQualityCollector,
            List<Prompt> promptSink) {
        Deque<Supplier<ChatResponse>> queue = new ArrayDeque<>(scriptedReplies);
        ChatModel rawModel = new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                if (promptSink != null) {
                    promptSink.add(prompt);
                }
                Supplier<ChatResponse> next = queue.pollFirst();
                if (next == null) {
                    return textResponse("{}");
                }
                return next.get();
            }
        };
        TracedChatModel traced = new TracedChatModel(
                rawModel, "qwen-plus", AgentModelProvider.DASHSCOPE_NATIVE, "https://dashscope.aliyuncs.com", null);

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
                drivingTool(DrivingKnowledgeTool.NAME, ctx -> new DrivingKnowledgeTool.Result(List.of()))
        ));

        Map<String, RoleAgentType> owners = new java.util.LinkedHashMap<>();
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
                                            adminAggregateRows == null ? List.of() : adminAggregateRows,
                                            List.of(), List.of(), List.of(), AS_OF);
                                }
                                return new RoleAgentFactBundle(
                                        context.analysisType(), List.of(), List.of(),
                                        List.of(), List.of(), List.of(), List.of(), AS_OF);
                            }
                        })
                        .toList());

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
                coachDetailCollector,
                new CoachStudentMonitorEngine(),
                schoolQualityCollector,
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

    private static List<RoleAgentFactRows.AggregateRow> screenshotAdminRows() {
        return List.of(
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
    }

    private static CoachStudentDetailCollector mockCoachCollector() {
        CoachStudentDetailCollector collector = mock(CoachStudentDetailCollector.class);
        CoachStudentDetailFacts.StudentPortrait stuA = new CoachStudentDetailFacts.StudentPortrait(
                101L, 1001L, "学员林明", 2, TODAY.minusDays(45),
                new CoachStudentDetailFacts.SubjectMockStats(1, 3, 92.0, 95, 100.0, 4, 1, AS_OF.minusDays(20)),
                CoachStudentDetailFacts.SubjectMockStats.empty(4),
                List.of(new CoachStudentDetailFacts.SubjectRealExamStats("SUBJECT2", 3, 2, 0, "FAILED", 75, TODAY.minusDays(3), null)),
                "SUBJECT2", 3, 2, "SUBJECT2", "FAILED", 75, TODAY.minusDays(3),
                null, null, 1, 2.5, 1, 0, 5, 10.5, 82.5, TODAY.minusDays(5), 1, AS_OF.plusDays(1), 5);
        when(collector.collectForCoach(anyLong(), anyLong(), any(), anyInt(), any()))
                .thenReturn(new CoachStudentDetailFacts.Snapshot(1L, 10L, 100L, 30, AS_OF, List.of(stuA)));
        return collector;
    }

    private static SchoolCoachQualityCollector mockSchoolCollector() {
        SchoolCoachQualityCollector collector = mock(SchoolCoachQualityCollector.class);
        SchoolCoachQualityFacts.CoachPortrait c1 = new SchoolCoachQualityFacts.CoachPortrait(
                10L, 100L, "教练王强", "科目二",
                4, 3.2, 3.0, 2, List.of("排队等候时间较长"),
                5, 4, 1, 0, 4, 8.0, 2,
                1, List.of(new SchoolCoachQualityFacts.SubjectRepeatSummary("SUBJECT2", "科目二", 1)),
                6, 2, 33.3, 10, 82.0, 60.0);
        when(collector.collectForSchool(anyLong(), anyInt(), any()))
                .thenReturn(new SchoolCoachQualityFacts.Snapshot(
                        1L, 365, AS_OF, List.of(c1), 1, Map.of("APPROVED", 12, "PENDING", 1)));
        return collector;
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

    private static SecurityUser adminUser() {
        return new SecurityUser(1L, "admin", "", "ADMIN", null, true);
    }

    private static ChatResponse textResponse(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }
}
