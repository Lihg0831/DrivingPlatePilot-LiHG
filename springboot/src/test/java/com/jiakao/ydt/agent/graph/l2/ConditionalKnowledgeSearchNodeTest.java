package com.jiakao.ydt.agent.graph.l2;

import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.tool.DrivingKnowledgeTool;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.dto.RagSearchResponse;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ConditionalKnowledgeSearchNodeTest {

    private ConditionalKnowledgeSearchNode node;

    @BeforeEach
    void setUp() {
        node = new ConditionalKnowledgeSearchNode();
    }

    @Test
    void triggersForStudentWhenWeakChaptersOrTypesExist() {
        SecurityUser student = new SecurityUser(101L, "stu101", "pwd", "STUDENT", null, true);
        LocalDateTime now = LocalDateTime.now();
        MockExamStatsTool.Stats stats = new MockExamStatsTool.Stats(
                1, 4, 82.5, 84, 50.0, List.of(78, 82, 86, 84), "稳定",
                List.of(1L), List.of("高速公路", "交通标志"), List.of("单选题"));
        WrongBookTool.Result wrongBook = new WrongBookTool.Result(
                1, 12, 15, List.of(), Map.of("高速公路", 9, "安全法", 3), Map.of("单选题", 12));
        DeterministicFactSnapshot.StudentFactsSnapshot snapshot =
                new DeterministicFactSnapshot.StudentFactsSnapshot(
                        new StudentProfileTool.Result(true, "科目一学员", "张三"),
                        stats, wrongBook, List.of(), List.of(), false, false, now, 2);

        DrivingKnowledgeTool knowledgeTool = mock(DrivingKnowledgeTool.class);
        RagSearchItem hit = new RagSearchItem("doc-1", 88L, 1, 1, "高速公路",
                "高速公路最低车速不得低于每小时60公里，最高不得超过每小时120公里。", Map.of(), 0.92f);
        when(knowledgeTool.execute(any())).thenReturn(new DrivingKnowledgeTool.Result(List.of(hit), true, "READY"));

        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        ConditionalKnowledgeSearchNode.Result result = node.evaluateForStudent(
                student, 1, 30, 3, "帮我安排复习", snapshot, knowledgeTool, null, recorder);

        assertThat(result.triggered()).isTrue();
        assertThat(result.knowledgeStatus()).isEqualTo("READY");
        assertThat(result.query()).contains("高速公路");
        assertThat(result.sources()).hasSize(1);
        assertThat(result.sources().get(0).id()).isEqualTo("doc-1");
        assertThat(result.snippets()).hasSize(1);
        assertThat(result.snippets().get(0)).contains("高速公路最低车速");
        assertThat(result.degraded()).isFalse();

        verify(knowledgeTool, times(1)).execute(any());
        assertThat(recorder.events()).hasSize(1);
        assertThat(recorder.spanEvents()).hasSize(2);
        assertThat(recorder.spanEvents().get(1).status()).isEqualTo(AgentTrajectoryEvent.SPAN_SUCCEEDED);
    }

    @Test
    void triggersForStudentWhenGoalMentionsDrivingKnowledgeKeywords() {
        SecurityUser student = new SecurityUser(101L, "stu101", "pwd", "STUDENT", null, true);
        LocalDateTime now = LocalDateTime.now();
        MockExamStatsTool.Stats emptyStats = new MockExamStatsTool.Stats(
                1, 0, 0.0, null, 0.0, List.of(), "数据不足", List.of(), List.of(), List.of());
        DeterministicFactSnapshot.StudentFactsSnapshot snapshot =
                new DeterministicFactSnapshot.StudentFactsSnapshot(
                        null, emptyStats, null, List.of(), List.of(), false, true, now, 1);

        DrivingKnowledgeTool knowledgeTool = mock(DrivingKnowledgeTool.class);
        when(knowledgeTool.execute(any())).thenReturn(new DrivingKnowledgeTool.Result(List.of(), true, "NO_HITS"));

        ConditionalKnowledgeSearchNode.Result result = node.evaluateForStudent(
                student, 1, 30, 3, "想重点了解夜间灯光与路口让行交规", snapshot, knowledgeTool, null, null);

        assertThat(result.triggered()).isTrue();
        assertThat(result.knowledgeStatus()).isEqualTo("NO_HITS");
        assertThat(result.query()).contains("灯光");
        assertThat(result.degraded()).isFalse();
        verify(knowledgeTool, times(1)).execute(any());
    }

    @Test
    void skipsForStudentWhenNoWeakItemsAndGenericGoal() {
        SecurityUser student = new SecurityUser(101L, "stu101", "pwd", "STUDENT", null, true);
        LocalDateTime now = LocalDateTime.now();
        MockExamStatsTool.Stats cleanStats = new MockExamStatsTool.Stats(
                1, 0, 0.0, null, 0.0, List.of(), "数据不足", List.of(), List.of(), List.of());
        WrongBookTool.Result emptyWrongBook = new WrongBookTool.Result(
                1, 0, 0, List.of(), Map.of(), Map.of());
        DeterministicFactSnapshot.StudentFactsSnapshot snapshot =
                new DeterministicFactSnapshot.StudentFactsSnapshot(
                        null, cleanStats, emptyWrongBook, List.of(), List.of(), false, true, now, 1);

        DrivingKnowledgeTool knowledgeTool = mock(DrivingKnowledgeTool.class);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");

        ConditionalKnowledgeSearchNode.Result result = node.evaluateForStudent(
                student, 1, 30, 3, "制定近期学习计划", snapshot, knowledgeTool, null, recorder);

        assertThat(result.triggered()).isFalse();
        assertThat(result.knowledgeStatus()).isEqualTo(ConditionalKnowledgeSearchNode.STATUS_SKIPPED_NOT_NEEDED);
        assertThat(result.sources()).isEmpty();
        assertThat(result.snippets()).isEmpty();
        assertThat(result.skipReason()).isNotBlank();
        assertThat(result.degraded()).isFalse();

        verifyNoInteractions(knowledgeTool);
        // Skipping should NOT increment toolCallCount, while recording a SKIPPED span
        assertThat(recorder.events()).isEmpty();
        assertThat(recorder.spanEvents()).hasSize(2);
        assertThat(recorder.spanEvents().get(1).status()).isEqualTo(AgentTrajectoryEvent.SPAN_SKIPPED);
    }

    @Test
    void triggersForCoachExamReadinessAndSkipsRoutineRiskReview() {
        LocalDateTime now = LocalDateTime.now();
        RoleAgentFactBundle readinessBundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.EXAM_READINESS,
                List.of(), List.of(), List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 4, 3, new BigDecimal("82.00"), 84, new BigDecimal("33.33"), 18, now, now)),
                List.of(), List.of(), now);

        RagSearchService ragSearchService = mock(RagSearchService.class);
        RagSearchItem item = new RagSearchItem("doc-k4", 201L, 4, 1, "安全文明驾驶",
                "雨雪天气应减速慢行并保持安全车距。", Map.of(), 0.88f);
        when(ragSearchService.search(any())).thenReturn(new RagSearchResponse("科目四", 4, 3, List.of(item)));

        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("coach_teaching_graph", "COACH");
        ConditionalKnowledgeSearchNode.Result readinessResult = node.evaluateForRole(
                RoleAgentAnalysisType.EXAM_READINESS, "", readinessBundle, 3, ragSearchService, null, recorder);

        assertThat(readinessResult.triggered()).isTrue();
        assertThat(readinessResult.knowledgeStatus()).isEqualTo("READY");
        assertThat(readinessResult.sources()).hasSize(1);
        assertThat(readinessResult.snippets()).containsExactly("雨雪天气应减速慢行并保持安全车距。");
        assertThat(readinessResult.degraded()).isFalse();
        verify(ragSearchService, times(1)).search(any());

        // Routine COACH STUDENT_RISK_REVIEW without theory focus skips RAG
        RagSearchService unusedRag = mock(RagSearchService.class);
        RoleAgentFactBundle riskBundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(), List.of(), List.of(), List.of(), now);
        ConditionalKnowledgeSearchNode.Result skipResult = node.evaluateForRole(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, "看看谁最近没练车", riskBundle, 3, unusedRag, null, null);
        assertThat(skipResult.triggered()).isFalse();
        assertThat(skipResult.knowledgeStatus()).isEqualTo(ConditionalKnowledgeSearchNode.STATUS_SKIPPED_NOT_NEEDED);
        verifyNoInteractions(unusedRag);
    }

    @Test
    void alwaysSkipsForSchoolAndAdmin() {
        LocalDateTime now = LocalDateTime.now();
        RagSearchService ragSearchService = mock(RagSearchService.class);

        RoleAgentFactBundle schoolBundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE, List.of(), List.of(), List.of(), List.of(), now);
        ConditionalKnowledgeSearchNode.Result schoolResult = node.evaluateForRole(
                RoleAgentAnalysisType.OPERATIONS_PULSE, "科目一交规考试分析", schoolBundle, 3,
                ragSearchService, null, null);
        assertThat(schoolResult.triggered()).isFalse();
        assertThat(schoolResult.knowledgeStatus()).isEqualTo(ConditionalKnowledgeSearchNode.STATUS_SKIPPED_NOT_NEEDED);

        RoleAgentFactBundle adminBundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE, List.of(), List.of(), List.of(), List.of(), now);
        ConditionalKnowledgeSearchNode.Result adminResult = node.evaluateForRole(
                RoleAgentAnalysisType.PLATFORM_PULSE, "题库法规与平台分析", adminBundle, 3,
                ragSearchService, null, null);
        assertThat(adminResult.triggered()).isFalse();
        assertThat(adminResult.knowledgeStatus()).isEqualTo(ConditionalKnowledgeSearchNode.STATUS_SKIPPED_NOT_NEEDED);

        verifyNoInteractions(ragSearchService);
    }

    @Test
    void handlesRagUnavailableAndExceptionsGracefullyWithoutFailingRun() {
        SecurityUser student = new SecurityUser(101L, "stu101", "pwd", "STUDENT", null, true);
        LocalDateTime now = LocalDateTime.now();
        MockExamStatsTool.Stats stats = new MockExamStatsTool.Stats(
                1, 2, 80.0, 80, 0.0, List.of(80, 80), "稳定",
                List.of(1L), List.of("高速公路"), List.of("单选题"));
        DeterministicFactSnapshot.StudentFactsSnapshot snapshot =
                new DeterministicFactSnapshot.StudentFactsSnapshot(
                        null, stats, null, List.of(), List.of(), false, false, now, 1);

        // Case 1: DrivingKnowledgeTool returns unavailable(RAG_UNAVAILABLE)
        DrivingKnowledgeTool unavailableTool = mock(DrivingKnowledgeTool.class);
        when(unavailableTool.execute(any()))
                .thenReturn(new DrivingKnowledgeTool.Result(List.of(), false, "RAG_UNAVAILABLE"));

        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        ConditionalKnowledgeSearchNode.Result r1 = node.evaluateForStudent(
                student, 1, 30, 3, "", snapshot, unavailableTool, null, recorder);

        assertThat(r1.triggered()).isTrue();
        assertThat(r1.knowledgeStatus()).isEqualTo("RAG_UNAVAILABLE");
        assertThat(r1.sources()).isEmpty();
        assertThat(r1.snippets()).isEmpty();
        assertThat(r1.degraded()).isTrue();
        assertThat(recorder.spanEvents().get(1).status()).isEqualTo(AgentTrajectoryEvent.SPAN_FAILED);

        // Case 2: RagSearchService throws RuntimeException
        RagSearchService throwingRag = mock(RagSearchService.class);
        when(throwingRag.search(any())).thenThrow(new RuntimeException("Milvus unavailable"));
        RoleAgentFactBundle readinessBundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.EXAM_READINESS, List.of(), List.of(), List.of(), List.of(), now);

        ConditionalKnowledgeSearchNode.Result r2 = node.evaluateForRole(
                RoleAgentAnalysisType.EXAM_READINESS, "科目一考试规则", readinessBundle, 3,
                throwingRag, null, null);
        assertThat(r2.triggered()).isTrue();
        assertThat(r2.knowledgeStatus()).isEqualTo("RAG_UNAVAILABLE");
        assertThat(r2.sources()).isEmpty();
        assertThat(r2.snippets()).isEmpty();
        assertThat(r2.degraded()).isTrue();
    }
}
