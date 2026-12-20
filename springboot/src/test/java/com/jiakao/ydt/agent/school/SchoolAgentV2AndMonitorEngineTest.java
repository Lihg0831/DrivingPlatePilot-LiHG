package com.jiakao.ydt.agent.school;

import com.jiakao.ydt.agent.dashboard.BusinessDashboardAssembler;
import com.jiakao.ydt.agent.dashboard.BusinessDashboardView;
import com.jiakao.ydt.agent.graph.config.AgentGraphConfigurationLoader;
import com.jiakao.ydt.agent.graph.config.AgentGraphDefinition;
import com.jiakao.ydt.agent.graph.l2.ConditionalKnowledgeSearchNode;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactCollector;
import com.jiakao.ydt.agent.graph.l2.L2GraphExecutionPipeline;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorRenderer;
import com.jiakao.ydt.agent.graph.l2.ToolResultProjector;
import com.jiakao.ydt.agent.graph.model.AgentGraphRequest;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeTemplates;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts.CoachPortrait;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts.Snapshot;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts.SubjectRepeatSummary;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.mapper.SchoolCoachQualityMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class SchoolAgentV2AndMonitorEngineTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 20);
    private static final LocalDateTime NOW = TODAY.atTime(10, 0);

    @Test
    void monitorEngineEvaluatesAllSixSchoolCoachRulesAccurately() {
        SchoolCoachMonitorEngine engine = new SchoolCoachMonitorEngine();

        // Coach 1: Low rating (3.2 stars, 2 low-star reviews), 2 repeat-exam students on SUBJECT2, 2 active students (low), 0 recent trainings (inactive)
        CoachPortrait c1 = new CoachPortrait(
                10L, 100L, "王教练", "C1科目二",
                5, 3.2, 3.0, 2, List.of("态度较急躁"),
                3, 2, 1, 0, 0, 0.0, 0,
                2, List.of(new SubjectRepeatSummary("SUBJECT2", "科目二", 2)),
                6, 2, 33.3, 10, 82.0, 60.0);

        // Coach 2: Overload (19 active), 8 stalled (42% >= 40% & >= 3), good rating (4.6)
        CoachPortrait c2 = new CoachPortrait(
                20L, 200L, "李教练", "C1全科",
                8, 4.6, 4.7, 0, List.of(),
                22, 19, 3, 8, 12, 24.0, 6,
                0, List.of(),
                10, 9, 90.0, 30, 93.0, 90.0);

        // Coach 3: Healthy coach (6 active, 4.8 stars, 0 repeat exams, active trainings)
        CoachPortrait c3 = new CoachPortrait(
                30L, 300L, "陈教练", "C2全科",
                6, 4.8, 4.8, 0, List.of(),
                8, 6, 2, 1, 8, 16.0, 4,
                0, List.of(),
                5, 5, 100.0, 15, 95.0, 93.3);

        Snapshot snapshot = new Snapshot(1L, 365, NOW, List.of(c1, c2, c3), 1, Map.of("APPROVED", 10));
        SchoolCoachMonitorEngine.MonitorReport report = engine.evaluate(snapshot, RoleAgentAnalysisType.OPERATIONS_PULSE);

        assertEquals(3, report.totalCoaches());
        assertEquals(2, report.highCount());
        assertEquals(0, report.mediumCount());
        assertEquals(1, report.normalCount());
        assertEquals(27, report.totalActiveStudents());
        assertEquals(2, report.totalRepeatExamStudents());
        assertEquals(1, report.lowRatingCoachCount());
        assertEquals(1, report.repeatExamCoachCount());
        assertEquals(1, report.lowStudentCoachCount());
        assertEquals(1, report.overloadCoachCount());

        SchoolCoachMonitorEngine.CoachFinding f1 = report.findings().stream()
                .filter(f -> f.coach().coachId().equals(10L)).findFirst().orElseThrow();
        assertTrue(f1.hits().stream().anyMatch(h -> SchoolCoachMonitorEngine.RULE_LOW_RATING.equals(h.ruleCode())));
        assertTrue(f1.hits().stream().anyMatch(h -> SchoolCoachMonitorEngine.RULE_STUDENT_REPEAT_EXAM.equals(h.ruleCode())));
        assertTrue(f1.hits().stream().anyMatch(h -> SchoolCoachMonitorEngine.RULE_LOW_STUDENTS.equals(h.ruleCode())));
        assertTrue(f1.hits().stream().anyMatch(h -> SchoolCoachMonitorEngine.RULE_INACTIVE_TRAINING.equals(h.ruleCode())));

        SchoolCoachMonitorEngine.CoachFinding f2 = report.findings().stream()
                .filter(f -> f.coach().coachId().equals(20L)).findFirst().orElseThrow();
        assertTrue(f2.hits().stream().anyMatch(h -> SchoolCoachMonitorEngine.RULE_OVERLOAD.equals(h.ruleCode())));
        assertTrue(f2.hits().stream().anyMatch(h -> SchoolCoachMonitorEngine.RULE_STALLED_STUDENTS.equals(h.ruleCode())));

        SchoolCoachMonitorEngine.CoachFinding f3 = report.findings().stream()
                .filter(f -> f.coach().coachId().equals(30L)).findFirst().orElseThrow();
        assertFalse(f3.isUnqualified());
    }

    @Test
    void collectorDetectsMultiStudentSameSubjectRepeatExamsExcludesRejectedAndRedactsSnippets() {
        SchoolCoachQualityMapper mapper = mock(SchoolCoachQualityMapper.class);
        when(mapper.selectCoaches(1L, null)).thenReturn(List.of(
                new SchoolCoachQualityMapper.CoachBaseRow(10L, 100L, "王教练", "科目二", NOW.minusDays(100))));
        when(mapper.countUnassignedStudents(1L)).thenReturn(0);
        when(mapper.selectEnrollmentStatusCounts(1L)).thenReturn(List.of());
        when(mapper.selectCoachReviews(eq(1L), any(), any(), any())).thenReturn(List.of(
                new SchoolCoachQualityMapper.CoachReviewItemRow(10L, 2, 3,
                        "态度很差，请联系 13912345678 投诉处理", NOW.minusDays(2))));
        when(mapper.selectAssignedStudents(eq(1L), any(), any(), any())).thenReturn(List.of(
                new SchoolCoachQualityMapper.SchoolStudentActivityRow(1L, 1001L, 10L, 2, TODAY.minusDays(40), NOW.minusDays(40), TODAY.minusDays(2), null, null),
                new SchoolCoachQualityMapper.SchoolStudentActivityRow(2L, 1002L, 10L, 2, TODAY.minusDays(40), NOW.minusDays(40), TODAY.minusDays(3), null, null)));
        when(mapper.selectRealExams(1L, null)).thenReturn(List.of(
                // Student 1: 2 FAILED on SUBJECT2 -> repeat exam
                new SchoolCoachQualityMapper.SchoolRealExamRow(1L, 10L, "SUBJECT2", "FAILED", 70, TODAY.minusDays(10)),
                new SchoolCoachQualityMapper.SchoolRealExamRow(1L, 10L, "SUBJECT2", "FAILED", 75, TODAY.minusDays(3)),
                // Student 2: 3 REJECTED (ignored) + 3 APPROVED/FAILED attempts -> repeat exam
                new SchoolCoachQualityMapper.SchoolRealExamRow(2L, 10L, "SUBJECT2", "REJECTED", null, TODAY.minusDays(25)),
                new SchoolCoachQualityMapper.SchoolRealExamRow(2L, 10L, "SUBJECT2", "FAILED", 68, TODAY.minusDays(20)),
                new SchoolCoachQualityMapper.SchoolRealExamRow(2L, 10L, "SUBJECT2", "FAILED", 72, TODAY.minusDays(12)),
                new SchoolCoachQualityMapper.SchoolRealExamRow(2L, 10L, "SUBJECT2", "APPROVED", null, TODAY.plusDays(2))));
        when(mapper.selectCoachTrainings(eq(1L), any(), any(), any(), any())).thenReturn(List.of(
                new SchoolCoachQualityMapper.CoachTrainingAggRow(10L, 4, new BigDecimal("8.0"), 2)));
        when(mapper.selectCoachTheoryStats(eq(1L), any(), any(), any())).thenReturn(List.of());

        SchoolCoachQualityCollector collector = new SchoolCoachQualityCollector(mapper);
        Snapshot snap = collector.collectForSchool(1L, 365, NOW);

        assertEquals(1, snap.coaches().size());
        CoachPortrait c = snap.coaches().get(0);
        assertEquals(2, c.repeatExamStudentCount());
        assertEquals("科目二 2 人", c.repeatSubjectsText());
        assertEquals(1, c.recentLowStarSnippets().size());
        assertFalse(c.recentLowStarSnippets().get(0).contains("13912345678"), "差评摘要必须脱敏手机号");
    }

    @Test
    void schoolAlertHookEmitsSystemAlertToSchoolManagersWithAutoForwardToCoach() {
        SchoolCoachQualityCollector collector = mock(SchoolCoachQualityCollector.class);
        SchoolCoachQualityMapper mapper = mock(SchoolCoachQualityMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        AlertNotificationService alertService = mock(AlertNotificationService.class);

        CoachPortrait lowRated = new CoachPortrait(
                10L, 100L, "王教练", "科目二",
                4, 3.0, 2.8, 3, List.of("讲得太快"),
                5, 5, 0, 0, 4, 8.0, 2,
                0, List.of(), 0, 0, null, 0, null, null);
        when(mapper.selectActiveSchoolUserIds(1L)).thenReturn(List.of(901L));
        when(collector.collectSingleCoach(eq(1L), eq(10L), anyInt(), any()))
                .thenReturn(new Snapshot(1L, 365, NOW, List.of(lowRated), 0, Map.of()));

        SchoolAlertMonitorService hook = new SchoolAlertMonitorService(
                collector, new SchoolCoachMonitorEngine(), mapper, schoolMapper, alertService);
        hook.onCoachEvent(1L, 10L, "COACH_REVIEW");

        ArgumentCaptor<AlertNotificationService.SystemAlertCommand> captor =
                ArgumentCaptor.forClass(AlertNotificationService.SystemAlertCommand.class);
        verify(alertService, times(1)).emitSystemAlert(captor.capture());
        AlertNotificationService.SystemAlertCommand cmd = captor.getValue();
        assertEquals(901L, cmd.recipientUserId());
        assertEquals(Roles.SCHOOL, cmd.recipientRole());
        assertEquals(SchoolCoachMonitorEngine.RULE_LOW_RATING, cmd.ruleCode());
        assertEquals("HIGH", cmd.severity());
        assertEquals("COACH", cmd.targetType());
        assertEquals(10L, cmd.targetId());
        assertEquals(100L, cmd.autoForwardUserId(), "高危教练预警应配置自动直发教练用户ID");
        assertEquals(Roles.COACH, cmd.autoForwardRole());
    }

    @Test
    void schoolV2PipelineCoversAllThreeAnalysisTypesWithCoachRemindTargetAndV1Rollback() {
        SchoolCoachQualityCollector collector = mock(SchoolCoachQualityCollector.class);
        CoachPortrait c1 = new CoachPortrait(
                10L, 100L, "王教练", "科目二",
                4, 3.2, 3.0, 2, List.of("沟通较急躁"),
                3, 2, 1, 0, 0, 0.0, 0,
                2, List.of(new SubjectRepeatSummary("SUBJECT2", "科目二", 2)),
                6, 2, 33.3, 10, 82.0, 60.0);
        when(collector.collectForSchool(eq(1L), anyInt(), any()))
                .thenReturn(new Snapshot(1L, 365, NOW, List.of(c1), 1, Map.of("APPROVED", 3)));

        AiAgentProperties props = new AiAgentProperties();
        props.getGraph().setDeterministicFactsEnabled(true);
        props.getGraph().setSchoolReportVersion("v2");

        AtomicInteger llmCalls = new AtomicInteger();
        ChatModel fakeModel = new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                llmCalls.incrementAndGet();
                String json = """
                        {
                          "headline": "本校 1 名教练触发高风险教学预警，建议尽快整改督导",
                          "plainActions": ["优先提醒王教练复盘科目二复考与学员评价问题"],
                          "sections": [
                            {"key": "school_overview", "title": "本校运营与教学总览", "markdown": "本校当前在职教练 1 名、在训学员 2 人、待分配 1 人，全校评价均星 3.2 星，高风险预警教练 1 名。"},
                            {"key": "unqualified_coaches", "title": "预警教练多维诊断", "markdown": "- **王教练**：评价均星 3.0 分（低星差评 2 条），在训仅 2 人且近 14 天培训 0 次，名下 2 名学员科目二实考多次未通过。"},
                            {"key": "student_progress_and_exams", "title": "学员进度与同科复考分析", "markdown": "全校共 2 名学员集中在科目二实考复考受阻，实考通过率 33.3%，需重点强化实操考前把关。"},
                            {"key": "governance_actions", "title": "近期督导与整改行动", "markdown": "1. 点击提醒教练整改按钮向王教练发送站内督导提醒。\\n2. 核对考场报考与培训签到记录，督促落实补训计划。"}
                          ]
                        }
                        """;
                return new ChatResponse(List.of(new Generation(new AssistantMessage(json))));
            }
        };

        L2GraphExecutionPipeline pipeline = new L2GraphExecutionPipeline(
                props,
                new DeterministicFactCollector(props),
                new ConditionalKnowledgeSearchNode(),
                new ToolResultProjector(props),
                new StructuredAuthorRenderer(),
                new BusinessDashboardAssembler(),
                new RoleAgentResultAssembler(),
                new RagContextAssembler(new AiRagProperties(), new RagProperties(), mock(RagSearchService.class)),
                (RagSearchService) null,
                new RoleAgentNarrativeVerifier(),
                new RoleAgentNarrativeTemplates(),
                null, null, null, null, null,
                collector,
                new SchoolCoachMonitorEngine());

        AgentGraphDefinition schoolDef = new AgentGraphConfigurationLoader().load().stream()
                .filter(g -> "school_operation_graph".equals(g.graphId()))
                .findFirst()
                .orElseThrow();
        AgentScope scope = new AgentScope(RoleAgentType.SCHOOL_OPERATION, 1L, null, "星辰驾校本校范围");

        for (RoleAgentAnalysisType type : List.of(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                RoleAgentAnalysisType.COACH_LOAD_REVIEW,
                RoleAgentAnalysisType.STUDENT_PROGRESS_RISK)) {
            L2GraphExecutionPipeline.L2Outcome outcome = pipeline.executeRole(
                    10L, scope, type,
                    AgentGraphRequest.forRole("school_operation_graph", RoleAgentType.SCHOOL_OPERATION.name(), type.name(), "", 365),
                    schoolDef, null, mock(RoleAgentFactCollector.class),
                    new TracedChatModel(fakeModel, "test-model"),
                    new AgentTrajectoryRecorder("school_operation_graph", "SCHOOL"),
                    System.nanoTime() + 30_000_000_000L, NOW, "v1", List.of());

            assertNotNull(outcome.roleResponse());
            assertFalse(outcome.roleResponse().degraded(), "School v2 应零降级交付，type=" + type);
            assertTrue(outcome.roleResponse().delivery().contains("## 本校运营与教学总览"));
            assertTrue(outcome.roleResponse().delivery().contains("## 预警教练多维诊断"));
            BusinessDashboardView dashboard = outcome.roleResponse().dashboard();
            assertNotNull(dashboard);
            assertEquals(5, dashboard.metricCards().size());
            assertEquals(3, dashboard.chartSeries().size());
            assertFalse(dashboard.highlights().isEmpty());
            assertNotNull(dashboard.highlights().get(0).remindTarget(), "预警教练卡片必须带一键提醒目标");
            assertEquals("COACH", dashboard.highlights().get(0).remindTarget().targetType());
            assertEquals(10L, dashboard.highlights().get(0).remindTarget().targetId());
        }
        assertEquals(3, llmCalls.get());

        // Empty coaches short-circuit -> 0 LLM calls
        when(collector.collectForSchool(eq(1L), anyInt(), any()))
                .thenReturn(new Snapshot(1L, 365, NOW, List.of(), 2, Map.of()));
        L2GraphExecutionPipeline.L2Outcome emptyOutcome = pipeline.executeRole(
                11L, scope, RoleAgentAnalysisType.OPERATIONS_PULSE,
                AgentGraphRequest.forRole("school_operation_graph", RoleAgentType.SCHOOL_OPERATION.name(),
                        RoleAgentAnalysisType.OPERATIONS_PULSE.name(), "", 365),
                schoolDef, null, mock(RoleAgentFactCollector.class),
                new TracedChatModel(fakeModel, "test-model"),
                new AgentTrajectoryRecorder("school_operation_graph", "SCHOOL"),
                System.nanoTime() + 30_000_000_000L, NOW, "v1", List.of());
        assertEquals("NO_DATA", emptyOutcome.roleResponse().resultState());
        assertEquals(3, llmCalls.get(), "无教练空态必须 0 LLM 短路");

        // v1 rollback switch bypasses SchoolCoachQualityCollector
        props.getGraph().setSchoolReportVersion("v1");
        RoleAgentFactCollector v1Fallback = mock(RoleAgentFactCollector.class);
        RoleAgentFactBundle emptyBundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), NOW);
        when(v1Fallback.collect(any(), any(), anyInt(), any()))
                .thenReturn(new RoleAgentFactCollector.RoleFacts(emptyBundle, false));
        L2GraphExecutionPipeline.L2Outcome v1Outcome = pipeline.executeRole(
                12L, scope, RoleAgentAnalysisType.OPERATIONS_PULSE,
                AgentGraphRequest.forRole("school_operation_graph", RoleAgentType.SCHOOL_OPERATION.name(),
                        RoleAgentAnalysisType.OPERATIONS_PULSE.name(), "", 365),
                schoolDef, null, v1Fallback,
                new TracedChatModel(fakeModel, "test-model"),
                new AgentTrajectoryRecorder("school_operation_graph", "SCHOOL"),
                System.nanoTime() + 30_000_000_000L, NOW, "v1", List.of());
        assertEquals("NO_DATA", v1Outcome.roleResponse().resultState());
        verify(v1Fallback, times(1)).collect(any(), any(), anyInt(), any());
    }

    @Test
    void schoolMapperSqlMatchesRealMysqlSchemaForBizReviewAndSchoolUserOwnership() throws Exception {
        var selectReviews = SchoolCoachQualityMapper.class.getMethod(
                "selectCoachReviews", Long.class, Long.class, LocalDateTime.class, LocalDateTime.class);
        String reviewSql = String.join("\n",
                selectReviews.getAnnotation(org.apache.ibatis.annotations.Select.class).value());
        assertFalse(reviewSql.contains("r.id"),
                "biz_review 主键为 student_user_id，不存在 id 列，禁止 ORDER BY r.id");
        assertTrue(reviewSql.contains("r.student_user_id"),
                "selectCoachReviews 必须使用 r.student_user_id 作为次序稳定列");

        var selectSchoolUsers = SchoolCoachQualityMapper.class.getMethod("selectActiveSchoolUserIds", Long.class);
        String schoolUserSql = String.join("\n",
                selectSchoolUsers.getAnnotation(org.apache.ibatis.annotations.Select.class).value());
        assertTrue(schoolUserSql.contains("sys_school") && schoolUserSql.contains("user_id"),
                "SCHOOL 账号在实库中通过 sys_school.user_id 归属驾校，不能仅查 sys_user.school_id");
    }
}
