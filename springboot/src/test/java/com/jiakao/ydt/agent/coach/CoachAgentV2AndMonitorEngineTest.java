package com.jiakao.ydt.agent.coach;

import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts.Snapshot;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts.StudentPortrait;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts.SubjectMockStats;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts.SubjectRealExamStats;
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
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.mapper.CoachStudentDetailMapper;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class CoachAgentV2AndMonitorEngineTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 20);
    private static final LocalDateTime NOW = TODAY.atTime(10, 0);

    @Test
    void monitorEngineSeparatesSubject1And4MocksAndEvaluatesAllFiveRules() {
        CoachStudentMonitorEngine engine = new CoachStudentMonitorEngine();

        // Student A: stage 4 with GREAT subject 1 mock (96) but BAD subject 4 mock (68 avg, 62 latest)
        // AND repeat-fail on SUBJECT3 (3 attempts, 2 fails)
        StudentPortrait stuA = new StudentPortrait(
                101L, 1001L, "林明", 4, TODAY.minusDays(60),
                new SubjectMockStats(1, 5, 96.0, 98, 100.0, 2, 0, NOW.minusDays(40)),
                new SubjectMockStats(4, 3, 68.0, 62, 0.0, 18, 6, NOW.minusDays(1)),
                List.of(new SubjectRealExamStats("SUBJECT3", 3, 2, 0, "FAILED", 70, TODAY.minusDays(5), null)),
                "SUBJECT3", 3, 2, "SUBJECT3", "FAILED", 70, TODAY.minusDays(5),
                "SUBJECT4", TODAY.plusDays(4),
                0, 0.0, 0, 0, 4, 8.0, 75.0, TODAY.minusDays(20), 0, null, 1);

        // Student B: stage 4 with BAD subject 1 (60) but GOOD subject 4 (94 avg, 96 latest) -> MUST NOT trigger MOCK_LOW!
        StudentPortrait stuB = new StudentPortrait(
                102L, 1002L, "周静", 4, TODAY.minusDays(50),
                new SubjectMockStats(1, 2, 60.0, 58, 0.0, 20, 5, NOW.minusDays(45)),
                new SubjectMockStats(4, 4, 94.0, 96, 100.0, 3, 0, NOW.minusDays(2)),
                List.of(new SubjectRealExamStats("SUBJECT3", 1, 0, 1, "PASSED", 95, TODAY.minusDays(10), null)),
                null, 0, 0, "SUBJECT3", "PASSED", 95, TODAY.minusDays(10),
                null, null,
                2, 4.0, 0, 2, 6, 12.0, 92.0, TODAY.minusDays(3), 1, NOW.plusDays(2), 2);

        // Student C: stage 2, failed SUBJECT2 once, stalled 35 days, upcoming SUBJECT2 in 3 days with 0 recent trainings
        StudentPortrait stuC = new StudentPortrait(
                103L, 1003L, "赵凯", 2, TODAY.minusDays(70),
                SubjectMockStats.empty(1), SubjectMockStats.empty(4),
                List.of(new SubjectRealExamStats("SUBJECT2", 1, 1, 0, "FAILED", 72, TODAY.minusDays(35), TODAY.plusDays(3))),
                "SUBJECT2", 1, 1, "SUBJECT2", "FAILED", 72, TODAY.minusDays(35),
                "SUBJECT2", TODAY.plusDays(3),
                0, 0.0, 0, 0, 1, 2.0, 70.0, TODAY.minusDays(35), 0, null, 35);

        Snapshot snapshot = new Snapshot(1L, 10L, 100L, 30, NOW, List.of(stuA, stuB, stuC));
        CoachStudentMonitorEngine.MonitorReport report = engine.evaluate(snapshot, RoleAgentAnalysisType.STUDENT_RISK_REVIEW, TODAY);

        assertEquals(3, report.totalStudents());
        assertEquals(2, report.highCount());
        assertEquals(0, report.mediumCount());
        assertEquals(1, report.normalCount());
        assertEquals(1, report.mockUnqualifiedCount());
        assertEquals(1, report.repeatExamBlockedCount());
        assertEquals(1, report.stalledCount());

        CoachStudentMonitorEngine.StudentFinding findA = report.findings().stream()
                .filter(f -> f.student().studentId().equals(101L)).findFirst().orElseThrow();
        assertTrue(findA.hits().stream().anyMatch(h -> CoachStudentMonitorEngine.RULE_EXAM_REPEAT_FAIL.equals(h.ruleCode())));
        assertTrue(findA.hits().stream().anyMatch(h -> CoachStudentMonitorEngine.RULE_MOCK_LOW.equals(h.ruleCode())));
        assertTrue(findA.hits().stream().anyMatch(h -> CoachStudentMonitorEngine.RULE_PRE_EXAM_RISK.equals(h.ruleCode())));

        CoachStudentMonitorEngine.StudentFinding findB = report.findings().stream()
                .filter(f -> f.student().studentId().equals(102L)).findFirst().orElseThrow();
        assertFalse(findB.isUnqualified(), "科目四达标不应受历史科目一低分误报");

        CoachStudentMonitorEngine.StudentFinding findC = report.findings().stream()
                .filter(f -> f.student().studentId().equals(103L)).findFirst().orElseThrow();
        assertTrue(findC.hits().stream().anyMatch(h -> CoachStudentMonitorEngine.RULE_REAL_EXAM_FAIL_ONCE.equals(h.ruleCode())));
        assertTrue(findC.hits().stream().anyMatch(h -> CoachStudentMonitorEngine.RULE_STAGE_STALLED.equals(h.ruleCode())));
        assertTrue(findC.hits().stream().anyMatch(h -> CoachStudentMonitorEngine.RULE_PRE_EXAM_RISK.equals(h.ruleCode())));
    }

    @Test
    void collectorExcludesRejectedRegistrationsFromRealExamAttemptsAndFails() {
        CoachStudentDetailMapper mapper = mock(CoachStudentDetailMapper.class);
        when(mapper.selectStudents(1L, 10L, null)).thenReturn(List.of(
                new CoachStudentDetailMapper.StudentBaseRow(101L, 1001L, "林明", 2, TODAY.minusDays(30), NOW.minusDays(30))));
        when(mapper.selectMockStatsBySubject(eq(1L), eq(10L), any(), any(), any())).thenReturn(List.of());
        when(mapper.selectWrongCountsBySubject(1L, 10L, null)).thenReturn(List.of());
        when(mapper.selectRealExams(1L, 10L, null)).thenReturn(List.of(
                new CoachStudentDetailMapper.RealExamRow(1L, 101L, "SUBJECT2", "REJECTED", null, TODAY.minusDays(20)),
                new CoachStudentDetailMapper.RealExamRow(2L, 101L, "SUBJECT2", "REJECTED", null, TODAY.minusDays(15)),
                new CoachStudentDetailMapper.RealExamRow(3L, 101L, "SUBJECT2", "FAILED", 75, TODAY.minusDays(5))));
        when(mapper.selectTrainings(eq(1L), eq(10L), any(), any(), any())).thenReturn(List.of());
        when(mapper.selectActivities(eq(1L), eq(10L), any(), any(), any())).thenReturn(List.of());

        CoachStudentDetailCollector collector = new CoachStudentDetailCollector(mapper);
        Snapshot snap = collector.collectForCoach(1L, 10L, 100L, 30, NOW);

        assertEquals(1, snap.students().size());
        StudentPortrait p = snap.students().get(0);
        assertEquals(1, p.realExams().size());
        assertEquals(1, p.realExams().get(0).attempts(), "REJECTED 审核驳回不得计入真实考试次数");
        assertEquals(1, p.realExams().get(0).failCount());
    }

    @Test
    void coachV2PipelineProducesDashboardWithRemindTargetsForAllThreeAnalysisTypesAndSupportsV1Rollback() {
        CoachStudentDetailCollector collector = mock(CoachStudentDetailCollector.class);
        StudentPortrait stu = new StudentPortrait(
                101L, 1001L, "林明", 2, TODAY.minusDays(45),
                new SubjectMockStats(1, 3, 92.0, 95, 100.0, 4, 1, NOW.minusDays(20)),
                SubjectMockStats.empty(4),
                List.of(new SubjectRealExamStats("SUBJECT2", 3, 2, 0, "FAILED", 75, TODAY.minusDays(3), null)),
                "SUBJECT2", 3, 2, "SUBJECT2", "FAILED", 75, TODAY.minusDays(3),
                null, null,
                1, 2.0, 1, 0, 5, 10.0, 82.0, TODAY.minusDays(5), 1, NOW.plusDays(1), 5);
        when(collector.collectForCoach(eq(1L), eq(10L), any(), anyInt(), any()))
                .thenReturn(new Snapshot(1L, 10L, 100L, 30, NOW, List.of(stu)));

        AiAgentProperties props = new AiAgentProperties();
        props.getGraph().setDeterministicFactsEnabled(true);
        props.getGraph().setCoachReportVersion("v2");

        AtomicInteger llmCalls = new AtomicInteger();
        ChatModel fakeModel = new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                llmCalls.incrementAndGet();
                String json = """
                        {
                          "headline": "名下 1 名学员中 1 人科目二复考受阻，建议优先一对一复盘",
                          "plainActions": ["优先提醒林明复盘科目二失分点后再约考"],
                          "sections": [
                            {"key": "roster_overview", "title": "名下学员整体画像", "markdown": "当前名下在册学员 1 人，处于科目二阶段，周期内完成 5 次培训合计 10 学时。"},
                            {"key": "unqualified_students", "title": "不合格与高风险学员诊断", "markdown": "- **林明**：科目二实考累计 3 次、未通过 2 次（最近 75 分），触发实考复考受阻高风险预警。"},
                            {"key": "targeted_guidance", "title": "理论与实操分类带教方案", "markdown": "- **实操复考重点**：针对林明科目二失分环节开展专项巩固练车，达标后再预约补考。"},
                            {"key": "next_actions", "title": "下一步跟进与提醒计划", "markdown": "1. 点击提醒按钮向林明发送科目二复盘提醒。\\n2. 核对近期练车记录并观察后续模拟与实操表现。"}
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
                new RagContextAssembler(new AiRagProperties(), new RagProperties(),
                        mock(com.jiakao.ydt.rag.service.RagSearchService.class)),
                (com.jiakao.ydt.rag.service.RagSearchService) null,
                new RoleAgentNarrativeVerifier(),
                new RoleAgentNarrativeTemplates(),
                null,
                null,
                null,
                collector,
                new CoachStudentMonitorEngine());

        AgentGraphDefinition coachDef = new AgentGraphConfigurationLoader().load().stream()
                .filter(g -> "coach_teaching_graph".equals(g.graphId()))
                .findFirst()
                .orElseThrow();
        AgentScope scope = new AgentScope(RoleAgentType.COACH_TEACHING, 1L, 10L, "本校张教练名下");

        for (RoleAgentAnalysisType type : List.of(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                RoleAgentAnalysisType.TEACHING_PLAN,
                RoleAgentAnalysisType.EXAM_READINESS)) {
            AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("coach_teaching_graph", "COACH");
            L2GraphExecutionPipeline.L2Outcome outcome = pipeline.executeRole(
                    1L, scope, type,
                    AgentGraphRequest.forRole("coach_teaching_graph", RoleAgentType.COACH_TEACHING.name(), type.name(), "", 30),
                    coachDef, null, mock(RoleAgentFactCollector.class),
                    new TracedChatModel(fakeModel, "test-model"),
                    recorder, System.nanoTime() + 30_000_000_000L, NOW, "v1", List.of());

            assertNotNull(outcome.roleResponse());
            assertFalse(outcome.roleResponse().degraded(), "Coach v2 应零降级交付，type=" + type);
            assertTrue(outcome.roleResponse().delivery().contains("## 名下学员整体画像"));
            assertTrue(outcome.roleResponse().delivery().contains("## 不合格与高风险学员诊断"));
            BusinessDashboardView dashboard = outcome.roleResponse().dashboard();
            assertNotNull(dashboard);
            assertEquals(5, dashboard.metricCards().size());
            assertFalse(dashboard.highlights().isEmpty());
            assertNotNull(dashboard.highlights().get(0).remindTarget(), "不合格学员卡片必须带一键提醒目标");
            assertEquals("STUDENT", dashboard.highlights().get(0).remindTarget().targetType());
            assertEquals(101L, dashboard.highlights().get(0).remindTarget().targetId());
        }
        assertEquals(3, llmCalls.get());

        // Empty roster short-circuits with 0 LLM calls
        when(collector.collectForCoach(eq(1L), eq(10L), any(), anyInt(), any()))
                .thenReturn(new Snapshot(1L, 10L, 100L, 30, NOW, List.of()));
        L2GraphExecutionPipeline.L2Outcome emptyOutcome = pipeline.executeRole(
                2L, scope, RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                AgentGraphRequest.forRole("coach_teaching_graph", RoleAgentType.COACH_TEACHING.name(),
                        RoleAgentAnalysisType.STUDENT_RISK_REVIEW.name(), "", 30),
                coachDef, null, mock(RoleAgentFactCollector.class),
                new TracedChatModel(fakeModel, "test-model"),
                new AgentTrajectoryRecorder("coach_teaching_graph", "COACH"), System.nanoTime() + 30_000_000_000L, NOW, "v1", List.of());
        assertEquals("NO_DATA", emptyOutcome.roleResponse().resultState());
        assertEquals(3, llmCalls.get(), "空名册必须 0 LLM 短路");

        // v1 rollback switch bypasses CoachStudentDetailCollector completely
        props.getGraph().setCoachReportVersion("v1");
        RoleAgentFactCollector v1Fallback = mock(RoleAgentFactCollector.class);
        RoleAgentFactBundle emptyBundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), NOW);
        when(v1Fallback.collect(any(), any(), anyInt(), any()))
                .thenReturn(new RoleAgentFactCollector.RoleFacts(emptyBundle, false));
        L2GraphExecutionPipeline.L2Outcome v1Outcome = pipeline.executeRole(
                3L, scope, RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                AgentGraphRequest.forRole("coach_teaching_graph", RoleAgentType.COACH_TEACHING.name(),
                        RoleAgentAnalysisType.STUDENT_RISK_REVIEW.name(), "", 30),
                coachDef, null, v1Fallback,
                new TracedChatModel(fakeModel, "test-model"),
                new AgentTrajectoryRecorder("coach_teaching_graph", "COACH"), System.nanoTime() + 30_000_000_000L, NOW, "v1", List.of());
        assertEquals("NO_DATA", v1Outcome.roleResponse().resultState());
        verify(v1Fallback, times(1)).collect(any(), any(), anyInt(), any());
    }
}
