package com.jiakao.ydt.agent.graph.l2;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.coach.CoachStudentDetailCollector;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardAssembler;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationValidator;
import com.jiakao.ydt.agent.graph.config.AgentGraphModelConfiguration;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentGraphResult;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphRegistry;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.graph.tool.GraphToolCallbackFactory;
import com.jiakao.ydt.agent.model.StudentPreferences;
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
import com.jiakao.ydt.agent.role.service.narrative.FactLevelClaimRule;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 全登录角色（学员/教练/驾校/管理员）零降级产品架构与严格事实门禁专项回归测试。
 */
class AllRoleZeroDegradationArchitectureTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 25);
    private static final LocalDateTime AS_OF = TODAY.atTime(10, 0, 0);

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

        runService = mock(AiAgentRunService.class);
        when(runService.start(any(), any(), any(), any(), anyLong())).thenReturn(701L);
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any())).thenReturn(701L);
        when(runService.start(any(), any(), any(), any(), anyLong(), anyLong(), any(), any())).thenReturn(701L);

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

    // ------------------------------------------------------------------
    // 1. Strict Fact Gate Tightening (Audit A2: no over-broad loopholes)
    // ------------------------------------------------------------------

    @Test
    void adminDataSectionsRejectFabricatedSmallCountsWhileMetaSectionsAllowStructuralMeta() {
        // Real DB has school_count=2, enrollment_total=37 (NO 8 anywhere in DB facts!)
        RoleAgentFactBundle adminFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("school_count", "ALL", 2, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 37, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 14, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 17, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "REJECTED", 6, AS_OF)),
                List.of(), List.of(), List.of(), AS_OF);

        String fabricatedCountInDataSection = """
                {
                  "headline": "平台共 2 家驾校，待处理报名 17 条",
                  "plainActions": ["复核 17 条待处理报名"],
                  "sections": [
                    {"key": "governance_conclusion", "title": "治理结论", "markdown": "平台在营驾校数量共 8 家，报名总数 37 条。"},
                    {"key": "risk_levels", "title": "风险分级", "markdown": "中风险：待处理报名 17 条、已拒绝 6 条。"},
                    {"key": "evidence_sources", "title": "证据来源", "markdown": "数据来源于平台 5 条聚合记录。"},
                    {"key": "recommended_handling", "title": "建议处置", "markdown": "1. 人工复核 17 条待处理报名记录，按近 7 天节律跟进。"},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "本次分析覆盖 5 条平台聚合统计记录（近 30 天），不含个人明细。"},
                    {"key": "ai_orchestration_notes", "title": "AI 治理检查中与本次编排自身相关的观察", "markdown": "本次通过 1 轮结构化作者合成 6 个治理章节并划分 3 类风险分层，全程仅执行只读核查。"}
                  ]
                }
                """;

        // Per-section gate MUST catch fabricated "8" in governance_conclusion (DATA section)
        // while accepting structural meta ("1 轮...6 个治理章节...3 类风险分层") in ai_orchestration_notes!
        StructuredAuthorRenderer.PerSectionRenderResult result = renderer.renderAndVerifyPerSection(
                StructuredAuthorContract.ADMIN_GRAPH_ID,
                StructuredAuthorContract.CONTRACT_V1,
                fabricatedCountInDataSection,
                adminFacts,
                RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY,
                30,
                Set.of(),
                Set.of("7", "14", "30", "60", "90"));

        assertThat(result.structuralOk()).isTrue();
        assertThat(result.failedViolations())
                .as("数据章节编造的小整数 8 必须被严格拦截，不得被宽泛常量白名单放行")
                .containsKey("governance_conclusion");
        assertThat(result.failedViolations().get("governance_conclusion")).contains("8");
        assertThat(result.validSections())
                .as("元数据与处置章节的合法结构表述必须放行")
                .containsKeys("risk_levels", "evidence_sources", "recommended_handling",
                        "data_coverage", "ai_orchestration_notes");
    }

    @Test
    void factLevelClaimRuleDoesNotUnlockStatusWordsFromGenericNumericOneOrZeroOrZeroCountAnomalies() {
        FactLevelClaimRule rule = new FactLevelClaimRule();

        // Student theory row with subject=1, attempts=1, wrongQuestionCount=0 MUST NOT unlock 正常/已启用/未启用/已停用
        RoleAgentFactBundle numericOneZeroBundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow("student_without_coach", "ALL", 0, AS_OF)),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        101L, "学员甲", 1, 1, new BigDecimal("88"), 88,
                        new BigDecimal("100"), 0, 0, List.of(), AS_OF, AS_OF)),
                List.of(), List.of(), AS_OF);

        Set<String> tokens = rule.deliveryAllowedTokens(numericOneZeroBundle);
        assertThat(tokens)
                .as("普通整数字段 1/0 与 count=0 的非异常聚合不得解锁 正常/已启用/已停用/异常")
                .doesNotContain("正常", "已启用", "未启用", "已停用", "异常");

        // Explicit onboarding row ("school_onboarding", "1") DOES unlock 正常/已启用
        RoleAgentFactBundle onboardingBundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("school_onboarding", "1", 8, AS_OF),
                        new RoleAgentFactRows.AggregateRow("student_without_coach", "ALL", 4, AS_OF)),
                List.of(), List.of(), List.of(), AS_OF);

        assertThat(rule.deliveryStatusTokens(onboardingBundle))
                .contains("正常", "已启用", "异常");
    }

    // ------------------------------------------------------------------
    // 2. Coach v2 & School v2 Prompt-to-Verifier Alignment (Zero False Degradation)
    // ------------------------------------------------------------------

    @Test
    void coachV2WithRepeatFailsEverydayProseAndBusinessCompoundsCompletesInOneCall() {
        CoachStudentDetailCollector collector = mock(CoachStudentDetailCollector.class);
        CoachStudentDetailFacts.StudentPortrait stuA = new CoachStudentDetailFacts.StudentPortrait(
                101L, 1001L, "学员林明", 2, TODAY.minusDays(45),
                new CoachStudentDetailFacts.SubjectMockStats(1, 3, 92.0, 95, 100.0, 4, 1, AS_OF.minusDays(20)),
                CoachStudentDetailFacts.SubjectMockStats.empty(4),
                List.of(new CoachStudentDetailFacts.SubjectRealExamStats("SUBJECT2", 3, 2, 0, "FAILED", 75, TODAY.minusDays(3), null)),
                "SUBJECT2", 3, 2, "SUBJECT2", "FAILED", 75, TODAY.minusDays(3),
                null, null,
                1, 2.5, 1, 0, 5, 10.5, 82.5, TODAY.minusDays(5), 1, AS_OF.plusDays(1), 5);
        CoachStudentDetailFacts.StudentPortrait stuB = new CoachStudentDetailFacts.StudentPortrait(
                102L, 1002L, "学员周静", 3, TODAY.minusDays(30),
                new CoachStudentDetailFacts.SubjectMockStats(1, 4, 94.0, 96, 100.0, 1, 0, AS_OF.minusDays(25)),
                CoachStudentDetailFacts.SubjectMockStats.empty(4),
                List.of(new CoachStudentDetailFacts.SubjectRealExamStats("SUBJECT2", 1, 0, 1, "PASSED", 92, TODAY.minusDays(10), null)),
                null, 0, 0, "SUBJECT2", "PASSED", 92, TODAY.minusDays(10),
                null, null,
                2, 4.0, 0, 2, 6, 12.0, 90.0, TODAY.minusDays(2), 1, AS_OF.plusDays(2), 2);
        when(collector.collectForCoach(anyLong(), anyLong(), any(), anyInt(), any()))
                .thenReturn(new CoachStudentDetailFacts.Snapshot(1L, 10L, 100L, 30, AS_OF, List.of(stuA, stuB)));

        // Realistic LLM prose containing: "未通过 2 次" (FactPair trap!), "科目2" (Arabic digit!),
        // "学员出勤正常", "已完成 5 次培训", "复盘未通过原因并排查异常波动", "教练团队"
        String realisticCoachJson = """
                {
                  "headline": "名下 2 名学员中 1 人科目二复考受阻，建议优先一对一复盘",
                  "plainActions": ["优先提醒学员林明复盘科目二失分点后再约考"],
                  "sections": [
                    {"key": "roster_overview", "title": "名下学员整体画像", "markdown": "名下在册学员规模 2 人，其中学员周静已完成 6 次实操培训、学员出勤正常；学员林明处于科目2阶段，已完成 5 次培训合计 10.5 学时。"},
                    {"key": "unqualified_students", "title": "不合格与高风险学员诊断", "markdown": "- **学员林明**：科目2实考累计 3 次、未通过 2 次（最近 75 分），触发实考复考受阻预警，需及时排查异常波动。"},
                    {"key": "targeted_guidance", "title": "理论与实操分类带教方案", "markdown": "- 围绕教练团队带教重点，针对学员林明复盘未通过原因并巩固科目2实操要点；学员周静保持正常推进即可。"},
                    {"key": "next_actions", "title": "下一步跟进与提醒计划", "markdown": "1. 优先向学员林明发送复盘提醒并核对近 14 天培训记录。\\n2. 持续观察全体学员出勤与后续模拟表现。"}
                  ]
                }
                """;

        AgentGraphExecutionService service = buildService(
                List.of(() -> textResponse(realisticCoachJson)), List.of(), collector, null);
        AgentGraphExecutionService.Execution exec = service.executeSync(
                new SecurityUser(10L, "coach", "", "COACH", 1L, true),
                AgentGraphRequest.forRole("coach_teaching_graph", "COACH_TEACHING", "STUDENT_RISK_REVIEW", "", 30));

        assertThat(exec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(exec.degraded()).isFalse();
        assertThat(exec.roleResponse().degraded()).isFalse();
        assertThat(exec.graphResult().orchestration().llmCallCount()).isEqualTo(1);
    }

    @Test
    void schoolV2WithReviewSnippetNumbersBusinessCompoundsAndMultiCoachCountsCompletesInOneCall() {
        SchoolCoachQualityCollector collector = mock(SchoolCoachQualityCollector.class);
        SchoolCoachQualityFacts.CoachPortrait c1 = new SchoolCoachQualityFacts.CoachPortrait(
                10L, 100L, "教练王强", "科目二",
                4, 3.2, 3.0, 2, List.of("每次等了25分钟才上车，沟通较急躁"),
                5, 4, 1, 0, 4, 8.0, 2,
                1, List.of(new SchoolCoachQualityFacts.SubjectRepeatSummary("SUBJECT2", "科目二", 1)),
                6, 2, 33.3, 10, 82.0, 60.0);
        SchoolCoachQualityFacts.CoachPortrait c2 = new SchoolCoachQualityFacts.CoachPortrait(
                20L, 200L, "教练李明", "科目三",
                6, 4.8, 4.8, 0, List.of(),
                10, 8, 2, 0, 8, 16.0, 4,
                1, List.of(new SchoolCoachQualityFacts.SubjectRepeatSummary("SUBJECT3", "科目三", 1)),
                8, 7, 87.5, 20, 94.0, 90.0);
        when(collector.collectForSchool(anyLong(), anyInt(), any()))
                .thenReturn(new SchoolCoachQualityFacts.Snapshot(
                        1L, 365, AS_OF, List.of(c1, c2), 1, Map.of("APPROVED", 12, "PENDING", 1)));

        // Realistic School LLM prose containing: low-star review snippet number "25分钟",
        // "教练评分偏低", "教练督导整改", "驾校管理", "名下 1 名学员未通过" while totalRepeatExamStudents=2!
        String realisticSchoolJson = """
                {
                  "headline": "本校 2 名教练中有 1 名低评分预警，需尽快整改督导",
                  "plainActions": ["针对教练王强评价偏低与学员反馈开展一对一复盘"],
                  "sections": [
                    {"key": "school_overview", "title": "本校运营与教学总览", "markdown": "本校在职教练 2 名、在训学员 12 人（待分配 1 人），驾校管理与整体教学运行正常，全校共 2 名学员存在同科复考受阻。"},
                    {"key": "unqualified_coaches", "title": "预警教练多维诊断", "markdown": "- **教练王强**：教练评分均星 3.0 星（低星差评 2 条，学员反馈等了 25 分钟才上车），名下 1 名学员科目2实考多次未通过。\\n- **教练李明**：教练评分 4.8 星，名下 1 名学员科目3同科复考需关注。"},
                    {"key": "student_progress_and_exams", "title": "学员进度与同科复考分析", "markdown": "全校共 2 名学员同科复考受阻，教练王强名下实考通过率 33.3%，需重点排查异常短板。"},
                    {"key": "governance_actions", "title": "近期督导与整改行动", "markdown": "1. 对教练王强开展教练督导整改谈话，改善排课等候体验。\\n2. 统筹教练负荷与生源分配，观察后续评价星级变化。"}
                  ]
                }
                """;

        AgentGraphExecutionService service = buildService(
                List.of(() -> textResponse(realisticSchoolJson)), List.of(), null, collector);
        AgentGraphExecutionService.Execution exec = service.executeSync(
                new SecurityUser(30L, "school", "", "SCHOOL", 1L, true),
                AgentGraphRequest.forRole("school_operation_graph", "SCHOOL_OPERATION", "OPERATIONS_PULSE", "", 365));

        assertThat(exec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(exec.degraded()).isFalse();
        assertThat(exec.roleResponse().degraded()).isFalse();
        assertThat(exec.graphResult().orchestration().llmCallCount()).isEqualTo(1);
    }

    // ------------------------------------------------------------------
    // 3. Resilient Parsing (Trailing Comma / Direct Markdown) & Transient Retry
    // ------------------------------------------------------------------

    @Test
    void tolerantParserRecoversTrailingCommaJsonAndDirectMarkdownSectionsWithoutDegrading() {
        List<RoleAgentFactRows.AggregateRow> adminRows = List.of(
                new RoleAgentFactRows.AggregateRow("school_count", "ALL", 8, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 37, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 17, AS_OF));

        // 1. Trailing comma inside JSON sections array
        String trailingCommaJson = """
                {
                  "headline": "平台在营驾校 8 家，待处理报名 17 条",
                  "plainActions": ["人工复核 17 条待处理报名",],
                  "sections": [
                    {"key": "governance_conclusion", "title": "治理结论", "markdown": "平台驾校 8 家，报名总数 37 条，待处理 17 条。"},
                    {"key": "risk_levels", "title": "风险分级", "markdown": "中风险：待处理报名 17 条。"},
                    {"key": "evidence_sources", "title": "证据来源", "markdown": "来源于平台聚合统计（3 条记录）。"},
                    {"key": "recommended_handling", "title": "建议处置", "markdown": "1. 人工复核 17 条待处理报名。"},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "覆盖近 30 天平台聚合记录，不含个人明细。"},
                    {"key": "ai_orchestration_notes", "title": "AI 治理检查中与本次编排自身相关的观察", "markdown": "采用 1 轮只读聚合核查。"},
                  ]
                }
                """;
        AgentGraphExecutionService svc1 = buildService(
                List.of(() -> textResponse(trailingCommaJson)), adminRows, null, null);
        AgentGraphExecutionService.Execution exec1 = svc1.executeSync(
                adminUser(),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "", 30));
        assertThat(exec1.degraded()).isFalse();
        assertThat(exec1.graphResult().orchestration().llmCallCount()).isEqualTo(1);

        // 2. LLM ignored JSON wrapper and returned clean Markdown with exact contract ## headings
        String directMarkdownReply = """
                ## 治理结论

                平台驾校 8 家，报名总数 37 条，待处理 17 条。

                ## 风险分级

                中风险：待处理报名 17 条，需跟进审批流转。

                ## 证据来源

                依据平台聚合统计共 3 条记录。

                ## 建议处置

                1. 人工复核 17 条待处理报名并记录进度。

                ## 数据覆盖范围

                本次覆盖近 30 天平台脱敏聚合数据。

                ## AI 治理检查中与本次编排自身相关的观察

                本次采用只读聚合核查，未执行任何写操作。
                """;
        AgentGraphExecutionService svc2 = buildService(
                List.of(() -> textResponse(directMarkdownReply)), adminRows, null, null);
        AgentGraphExecutionService.Execution exec2 = svc2.executeSync(
                adminUser(),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "", 30));
        assertThat(exec2.degraded()).isFalse();
        assertThat(exec2.graphResult().orchestration().llmCallCount()).isEqualTo(1);
        assertThat(exec2.roleResponse().delivery()).contains("## 治理结论", "## AI 治理检查中与本次编排自身相关的观察");
    }

    @Test
    void transientFirstCallProviderErrorRecoversOnSingleRetryWithoutDegradingAcrossRoles() {
        List<RoleAgentFactRows.AggregateRow> adminRows = List.of(
                new RoleAgentFactRows.AggregateRow("school_count", "ALL", 8, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 17, AS_OF));
        String validAdminReply = """
                {
                  "headline": "平台驾校 8 家，待处理报名 17 条",
                  "plainActions": ["复核 17 条待处理报名"],
                  "sections": [
                    {"key": "governance_conclusion", "title": "治理结论", "markdown": "平台在营驾校 8 家，待处理报名 17 条。"},
                    {"key": "risk_levels", "title": "风险分级", "markdown": "中风险：待处理报名 17 条。"},
                    {"key": "evidence_sources", "title": "证据来源", "markdown": "依据平台聚合统计（2 条记录）。"},
                    {"key": "recommended_handling", "title": "建议处置", "markdown": "1. 人工复核 17 条待处理报名。"},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "覆盖近 30 天平台聚合记录，不含个人明细。"},
                    {"key": "ai_orchestration_notes", "title": "AI 治理检查中与本次编排自身相关的观察", "markdown": "采用 1 轮只读聚合核查。"}
                  ]
                }
                """;

        AtomicInteger calls = new AtomicInteger();
        AgentGraphExecutionService adminSvc = buildService(
                List.of(
                        () -> {
                            calls.incrementAndGet();
                            throw new RuntimeException("HTTP 503 temporary upstream timeout");
                        },
                        () -> {
                            calls.incrementAndGet();
                            return textResponse(validAdminReply);
                        }),
                adminRows, null, null);

        AgentGraphExecutionService.Execution exec = adminSvc.executeSync(
                adminUser(),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "", 30));

        assertThat(calls.get()).isEqualTo(2);
        assertThat(exec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(exec.degraded()).isFalse();
        assertThat(exec.roleResponse().degraded()).isFalse();
        assertThat(exec.roleResponse().delivery()).doesNotContain("[降级]");
    }

    // ------------------------------------------------------------------
    // 4. Unified Surgical Section Repair for ADMIN (and all 4 roles)
    // ------------------------------------------------------------------

    @Test
    void adminSurgicallyPatchesSingleFailingSectionWithoutDegradingWhileMajorityFailureStillDegrades() {
        List<RoleAgentFactRows.AggregateRow> adminRows = List.of(
                new RoleAgentFactRows.AggregateRow("school_count", "ALL", 8, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 37, AS_OF),
                new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 17, AS_OF));

        // 1/6 bad (risk_levels fabricates 999, retry still fabricates 888) -> surgical patch, COMPLETED, degraded=false!
        String oneBad = """
                {
                  "headline": "平台驾校 8 家，待处理报名 17 条",
                  "plainActions": ["复核 17 条待处理报名"],
                  "sections": [
                    {"key": "governance_conclusion", "title": "治理结论", "markdown": "平台在营驾校 8 家，报名总数 37 条。"},
                    {"key": "risk_levels", "title": "风险分级", "markdown": "高风险：存在 999 条虚构故障。"},
                    {"key": "evidence_sources", "title": "证据来源", "markdown": "依据平台聚合统计（3 条记录）。"},
                    {"key": "recommended_handling", "title": "建议处置", "markdown": "1. 人工复核 17 条待处理报名。"},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "覆盖近 30 天平台聚合记录，不含个人明细。"},
                    {"key": "ai_orchestration_notes", "title": "AI 治理检查中与本次编排自身相关的观察", "markdown": "采用只读聚合核查。"}
                  ]
                }
                """;
        String retryStillBad = """
                {"sections":[{"key":"risk_levels","title":"风险分级","markdown":"仍存在 888 条虚构异常。"}]}
                """;

        AgentGraphExecutionService svc = buildService(
                List.of(() -> textResponse(oneBad), () -> textResponse(retryStillBad)), adminRows, null, null);
        AgentGraphExecutionService.Execution exec = svc.executeSync(
                adminUser(),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "", 30));

        assertThat(exec.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_COMPLETED);
        assertThat(exec.degraded()).isFalse();
        assertThat(exec.roleResponse().degraded()).isFalse();
        assertThat(exec.roleResponse().delivery())
                .doesNotContain("999", "888", AgentGraphResult.DEGRADE_LABEL)
                .contains("平台在营驾校 8 家")
                .contains("## 风险分级");
        assertThat(exec.recorder().spanEvents().stream()
                .map(e -> e.summary() == null ? "" : e.summary())
                .anyMatch(s -> s.contains("section_patched=risk_levels"))).isTrue();

        // 4/6 bad (> half) twice -> still degrades cleanly with readable 6-section Chinese fallback
        String fourBad = """
                {
                  "sections": [
                    {"key": "governance_conclusion", "title": "治理结论", "markdown": "虚构 999 条。"},
                    {"key": "risk_levels", "title": "风险分级", "markdown": "虚构 999 条。"},
                    {"key": "evidence_sources", "title": "证据来源", "markdown": "虚构 999 条。"},
                    {"key": "recommended_handling", "title": "建议处置", "markdown": "虚构 999 条。"},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "覆盖近 30 天聚合记录。"},
                    {"key": "ai_orchestration_notes", "title": "AI 治理检查中与本次编排自身相关的观察", "markdown": "只读核查。"}
                  ]
                }
                """;
        AgentGraphExecutionService svcBad = buildService(
                List.of(() -> textResponse(fourBad), () -> textResponse(fourBad)), adminRows, null, null);
        AgentGraphExecutionService.Execution execBad = svcBad.executeSync(
                adminUser(),
                AgentGraphRequest.forRole("admin_governance_graph", "ADMIN_GOVERNANCE", "PLATFORM_PULSE", "", 30));
        assertThat(execBad.graphResult().status()).isEqualTo(AgentGraphResult.STATUS_DEGRADED);
        assertThat(execBad.degraded()).isTrue();
    }

    @Test
    void coachAndSchoolV1FallbackMarkdownAvoidsGenericDegradedBoilerplate() {
        properties.getGraph().setCoachReportVersion(AiAgentProperties.Graph.REPORT_V1);
        properties.getGraph().setSchoolReportVersion(AiAgentProperties.Graph.REPORT_V1);

        AgentGraphExecutionService svc = buildService(
                List.of(() -> textResponse("{broken"), () -> textResponse("{broken")), List.of(), null, null);
        AgentGraphExecutionService.Execution coachExec = svc.executeSync(
                new SecurityUser(10L, "coach", "", "COACH", 1L, true),
                AgentGraphRequest.forRole("coach_teaching_graph", "COACH_TEACHING", "TEACHING_PLAN", "", 30));

        assertThat(coachExec.roleResponse().delivery())
                .contains("## 本期教学重点", "## 按优先级排序的学员分组建议", "## 每个重点对应的训练动作", "## 复习节奏")
                .doesNotContain("本次分析已基于服务端只读事实降级汇总");
    }

    // ------------------------------------------------------------------
    // Wiring helpers
    // ------------------------------------------------------------------

    private AgentGraphExecutionService buildService(
            List<Supplier<ChatResponse>> scriptedCalls,
            List<RoleAgentFactRows.AggregateRow> adminRows,
            CoachStudentDetailCollector coachDetailCollector,
            SchoolCoachQualityCollector schoolQualityCollector) {
        Deque<Supplier<ChatResponse>> queue = new ArrayDeque<>(scriptedCalls);
        ChatModel rawModel = prompt -> {
            Supplier<ChatResponse> next = queue.pollFirst();
            return next == null ? textResponse("") : next.get();
        };
        TracedChatModel traced = new TracedChatModel(rawModel, AgentGraphModelConfiguration.AGENT_GRAPH_MODEL);

        DrivingAgentToolRegistry drivingTools = new DrivingAgentToolRegistry(List.of(
                drivingTool(StudentProfileTool.NAME, ctx ->
                        new StudentProfileTool.Result(true, "学员档案可用", "学员小明", 1, true, TODAY.minusDays(20), "星辰驾校", "张教练")),
                drivingTool(MockExamStatsTool.NAME, ctx ->
                        new MockExamStatsTool.Stats(1, 5, 84.0, 86, 40.0, List.of(78, 86), "上升",
                                List.of(11L), List.of("高速公路"), List.of("单选题"))),
                drivingTool(WrongBookTool.NAME, ctx ->
                        new WrongBookTool.Result(1, 10, 14, List.of(), Map.of("高速公路", 10), Map.of("单选题", 10))),
                drivingTool(StudentQuestionActionTool.NAME, ctx ->
                        new StudentQuestionActionTool.Result(1, 2, 1, Map.of("高速公路", 2), Map.of("高速公路", 1))),
                drivingTool(StudentProgressContextTool.NAME, ctx ->
                        new StudentProgressContextTool.Result(TODAY.plusDays(10), "APPROVED", "城东考场", 0, List.of(),
                                1, AS_OF.plusDays(2), 2, new BigDecimal("4"))),
                drivingTool(DrivingKnowledgeTool.NAME, ctx -> new DrivingKnowledgeTool.Result(List.of()))));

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
                                if ("ADMIN_FACTS".equals(e.getKey())) {
                                    return new RoleAgentFactBundle(
                                            context.analysisType(), List.of(), List.of(),
                                            adminRows, List.of(), List.of(), List.of(), AS_OF);
                                }
                                if (e.getValue() == RoleAgentType.COACH_TEACHING && "COACH_FACTS".equals(e.getKey())) {
                                    return new RoleAgentFactBundle(
                                            context.analysisType(),
                                            List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                                                    101L, "学员林明", 2, AS_OF.minusDays(2), TODAY.minusDays(3),
                                                    "SUBJECT2", 62, "FAILED", true, AS_OF)),
                                            List.of(), List.of(),
                                            List.of(new RoleAgentFactRows.TheoryPracticeRow(
                                                    101L, "学员林明", 1, 3, new BigDecimal("68"), 62,
                                                    new BigDecimal("33.33"), 8, AS_OF.minusDays(1), AS_OF)),
                                            List.of(), List.of(), AS_OF);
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
