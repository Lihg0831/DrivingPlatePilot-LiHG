package com.jiakao.ydt.agent.graph.l2;

import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.DrivingAgentStep;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProfileTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DeterministicFactCollectorTest {

    private AiAgentProperties properties;
    private DeterministicFactCollector collector;

    @BeforeEach
    void setUp() {
        properties = new AiAgentProperties();
        properties.getGraph().setDeterministicFactsConcurrency(2);
        collector = new DeterministicFactCollector(properties, new RoleAgentResultAssembler());
    }

    @AfterEach
    void tearDown() {
        collector.shutdown();
    }

    @Test
    void collectsStudentFactsDeterministicallyWithZeroLlmCallsAndBoundedConcurrency() {
        SecurityUser student = studentUser(101L, "stu101");
        StudentAgentScopeResolver.StudentScope scope =
                new StudentAgentScopeResolver.StudentScope(101L, "STUDENT", "当前登录学员本人的数据", 30);
        DrivingAgentToolContext ctx = new DrivingAgentToolContext(
                student, new DrivingAgentRequest(1, 30, "准备科目一考试", 3), Map.of());

        AtomicInteger active = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();

        StudentProfileTool profileTool = mock(StudentProfileTool.class);
        MockExamStatsTool examTool = mock(MockExamStatsTool.class);
        WrongBookTool wrongBookTool = mock(WrongBookTool.class);

        when(profileTool.execute(any())).thenAnswer(inv -> trackConcurrency(active, peak, 60L,
                new StudentProfileTool.Result(true, "科目一在读学员", "张三")));
        when(examTool.execute(any())).thenAnswer(inv -> trackConcurrency(active, peak, 30L,
                new MockExamStatsTool.Stats(1, 5, 84.67, 88, 60.0,
                        List.of(78, 82, 85, 90, 88), "上升",
                        List.of(10L, 11L), List.of("高速公路", "交通标志"), List.of("单选题"))));
        when(wrongBookTool.execute(any())).thenAnswer(inv -> trackConcurrency(active, peak, 10L,
                new WrongBookTool.Result(1, 24, 25, List.of(),
                        Map.of("高速公路", 19, "交通标志", 5), Map.of("单选题", 14, "判断题", 10))));

        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        AgentTrajectoryRecorder.SpanHandle parent = recorder.beginSpan(
                AgentTrajectoryEvent.SPAN_EXPERT, "l2_facts", "", "L2 确定性取证");

        DeterministicFactSnapshot.StudentFactsSnapshot snapshot = collector.collectStudentFacts(
                scope, ctx, profileTool, examTool, wrongBookTool, recorder, 5_000L);

        recorder.endSpan(parent, AgentTrajectoryEvent.SPAN_SUCCEEDED, "", "取证完成");

        assertThat(snapshot.degraded()).isFalse();
        assertThat(snapshot.empty()).isFalse();
        assertThat(snapshot.profile()).isNotNull();
        assertThat(snapshot.profile().displayName()).isEqualTo("张三");
        assertThat(snapshot.examStats().examCount()).isEqualTo(5);
        assertThat(snapshot.wrongBook().questionCount()).isEqualTo(24);
        assertThat(snapshot.factCutoffAt()).isNotNull();

        // Peak concurrency strictly <= 2
        assertThat(peak.get()).isBetween(1, 2);
        assertThat(snapshot.maxObservedConcurrency()).isBetween(1, 2);

        // Deterministic fixed step order regardless of finish order (WRONG_BOOK finished first, PROFILE last)
        assertThat(snapshot.steps())
                .extracting(DrivingAgentStep::getTool)
                .containsExactly(StudentProfileTool.NAME, MockExamStatsTool.NAME, WrongBookTool.NAME);
        assertThat(snapshot.steps())
                .allMatch(step -> step.getStatus() == DrivingAgentStep.Status.SUCCEEDED);

        // 0 LLM calls, 3 TOOL events, clean paired TOOL spans linked to parent span
        assertThat(recorder.llmCallCount()).isZero();
        assertThat(recorder.metricsSnapshot(false, null).llmCalls()).isZero();
        assertThat(recorder.metricsSnapshot(false, null).toolCalls()).isEqualTo(3);

        List<AgentTrajectoryEvent> toolSpans = recorder.spanEvents().stream()
                .filter(e -> AgentTrajectoryEvent.SPAN_TOOL.equals(e.spanType()))
                .toList();
        assertThat(toolSpans).hasSize(6);
        assertThat(toolSpans).allMatch(e -> parent.spanId().equals(e.parentSpanId()));
        Map<String, List<AgentTrajectoryEvent>> bySpanId = toolSpans.stream()
                .collect(Collectors.groupingBy(AgentTrajectoryEvent::spanId));
        assertThat(bySpanId).hasSize(3);
        bySpanId.values().forEach(pair -> {
            assertThat(pair).hasSize(2);
            assertThat(pair.get(0).status()).isEqualTo(AgentTrajectoryEvent.SPAN_STARTED);
            assertThat(pair.get(1).status()).isEqualTo(AgentTrajectoryEvent.SPAN_SUCCEEDED);
            assertThat(pair.get(1).durationMs()).isNotNegative();
        });
    }

    @Test
    void enforcesPeakConcurrencyAtMostTwoEvenWhenConfiguredHigherAndManyTasksSubmitted() {
        AiAgentProperties overProps = new AiAgentProperties();
        overProps.getGraph().setDeterministicFactsConcurrency(8); // must clamp to 2
        DeterministicFactCollector clampedCollector =
                new DeterministicFactCollector(overProps, new RoleAgentResultAssembler());
        try {
            AgentScope coachScope = new AgentScope(RoleAgentType.COACH_TEACHING, 10L, 20L, "教练本人");
            LocalDateTime cutoff = LocalDateTime.now();
            AtomicInteger active = new AtomicInteger();
            AtomicInteger peak = new AtomicInteger();

            List<DeterministicFactCollector.NamedFactTask> tasks = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                final int idx = i;
                long delayMs = (6 - i) * 15L; // reverse completion order
                tasks.add(new DeterministicFactCollector.NamedFactTask("COACH_TASK_" + idx, () ->
                        trackConcurrency(active, peak, delayMs, new RoleAgentFactBundle(
                                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                                List.of(), List.of(),
                                List.of(new RoleAgentFactRows.AggregateRow("exam_status", "PASSED", idx + 1L, cutoff)),
                                List.of(), cutoff))));
            }

            AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("coach_teaching_graph", "COACH");
            DeterministicFactSnapshot.RoleFactsSnapshot snapshot = clampedCollector.collectRoleFacts(
                    RoleAgentAnalysisType.STUDENT_RISK_REVIEW, coachScope, cutoff, tasks, recorder, 5_000L);

            assertThat(peak.get()).isLessThanOrEqualTo(2);
            assertThat(snapshot.maxObservedConcurrency()).isLessThanOrEqualTo(2);
            assertThat(snapshot.degraded()).isFalse();
            assertThat(snapshot.steps())
                    .extracting(AiAgentToolTrace::tool)
                    .containsExactly("COACH_TASK_0", "COACH_TASK_1", "COACH_TASK_2",
                            "COACH_TASK_3", "COACH_TASK_4", "COACH_TASK_5");
            assertThat(recorder.llmCallCount()).isZero();
        } finally {
            clampedCollector.shutdown();
        }

        // Also verify concurrency = 1 strictly serializes tasks
        AiAgentProperties serialProps = new AiAgentProperties();
        serialProps.getGraph().setDeterministicFactsConcurrency(1);
        DeterministicFactCollector serialCollector =
                new DeterministicFactCollector(serialProps, new RoleAgentResultAssembler());
        try {
            AgentScope adminScope = new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台全局");
            LocalDateTime cutoff = LocalDateTime.now();
            AtomicInteger active = new AtomicInteger();
            AtomicInteger peak = new AtomicInteger();
            List<DeterministicFactCollector.NamedFactTask> tasks = List.of(
                    new DeterministicFactCollector.NamedFactTask("ADMIN_A", () ->
                            trackConcurrency(active, peak, 25L, new RoleAgentFactBundle(
                                    RoleAgentAnalysisType.PLATFORM_PULSE, List.of(), List.of(),
                                    List.of(new RoleAgentFactRows.AggregateRow("school_count", "ALL", 12L, cutoff)),
                                    List.of(), cutoff))),
                    new DeterministicFactCollector.NamedFactTask("ADMIN_B", () ->
                            trackConcurrency(active, peak, 25L, new RoleAgentFactBundle(
                                    RoleAgentAnalysisType.PLATFORM_PULSE, List.of(), List.of(),
                                    List.of(new RoleAgentFactRows.AggregateRow("coach_count", "ALL", 40L, cutoff)),
                                    List.of(), cutoff)))
            );
            DeterministicFactSnapshot.RoleFactsSnapshot snapshot = serialCollector.collectRoleFacts(
                    RoleAgentAnalysisType.PLATFORM_PULSE, adminScope, cutoff, tasks, null, 5_000L);
            assertThat(peak.get()).isEqualTo(1);
            assertThat(snapshot.maxObservedConcurrency()).isEqualTo(1);
        } finally {
            serialCollector.shutdown();
        }
    }

    @Test
    void collectsRoleFactsForCoachSchoolAndAdminWithZeroLlmCalls() {
        LocalDateTime cutoff = LocalDateTime.now();

        // COACH
        AgentScope coachScope = new AgentScope(RoleAgentType.COACH_TEACHING, 1L, 11L, "教练11");
        RoleAgentFactCollector coachFactCollector = mock(RoleAgentFactCollector.class);
        RoleAgentFactBundle coachBundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        "学员甲", 1, cutoff, null, "SUBJECT2", 78, "FAILED", true, cutoff)),
                List.of(), List.of(), List.of(), cutoff);
        when(coachFactCollector.collect(coachScope, RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 30, cutoff))
                .thenReturn(new RoleAgentFactCollector.RoleFacts(coachBundle, false));
        AgentTrajectoryRecorder coachRecorder = new AgentTrajectoryRecorder("coach_teaching_graph", "COACH");
        DeterministicFactSnapshot.RoleFactsSnapshot coachSnap = collector.collectRoleFacts(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, coachScope, 30, cutoff,
                coachFactCollector, coachRecorder, 5_000L);
        assertThat(coachSnap.empty()).isFalse();
        assertThat(coachSnap.degraded()).isFalse();
        assertThat(coachSnap.bundle().studentRisks()).hasSize(1);
        assertThat(coachRecorder.llmCallCount()).isZero();
        assertThat(coachRecorder.spanEvents()).hasSize(2);

        // SCHOOL
        AgentScope schoolScope = new AgentScope(RoleAgentType.SCHOOL_OPERATION, 2L, null, "驾校2");
        RoleAgentFactCollector schoolFactCollector = mock(RoleAgentFactCollector.class);
        RoleAgentFactBundle schoolBundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(),
                List.of(new RoleAgentFactRows.CoachLoadRow("教练王", 18, 4, 22, cutoff)),
                List.of(new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 7, cutoff)),
                List.of(), cutoff);
        when(schoolFactCollector.collect(schoolScope, RoleAgentAnalysisType.OPERATIONS_PULSE, 90, cutoff))
                .thenReturn(new RoleAgentFactCollector.RoleFacts(schoolBundle, false));
        AgentTrajectoryRecorder schoolRecorder = new AgentTrajectoryRecorder("school_operation_graph", "SCHOOL");
        DeterministicFactSnapshot.RoleFactsSnapshot schoolSnap = collector.collectRoleFacts(
                RoleAgentAnalysisType.OPERATIONS_PULSE, schoolScope, 90, cutoff,
                schoolFactCollector, schoolRecorder, 5_000L);
        assertThat(schoolSnap.empty()).isFalse();
        assertThat(schoolSnap.bundle().coachLoads()).hasSize(1);
        assertThat(schoolRecorder.llmCallCount()).isZero();

        // ADMIN
        AgentScope adminScope = new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台全局");
        RoleAgentFactCollector adminFactCollector = mock(RoleAgentFactCollector.class);
        RoleAgentFactBundle adminBundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 80, cutoff)),
                List.of(), cutoff);
        when(adminFactCollector.collect(adminScope, RoleAgentAnalysisType.PLATFORM_PULSE, 365, cutoff))
                .thenReturn(new RoleAgentFactCollector.RoleFacts(adminBundle, false));
        AgentTrajectoryRecorder adminRecorder = new AgentTrajectoryRecorder("admin_governance_graph", "ADMIN");
        DeterministicFactSnapshot.RoleFactsSnapshot adminSnap = collector.collectRoleFacts(
                RoleAgentAnalysisType.PLATFORM_PULSE, adminScope, 365, cutoff,
                adminFactCollector, adminRecorder, 5_000L);
        assertThat(adminSnap.empty()).isFalse();
        assertThat(adminSnap.bundle().aggregates()).hasSize(1);
        assertThat(adminRecorder.llmCallCount()).isZero();
    }

    @Test
    void enforcesScopeIsolationAcrossConcurrentRunsOfDifferentRolesAndUsers() throws Exception {
        // 1. Direct scope mismatch rejection (student userId mismatch)
        SecurityUser studentA = studentUser(101L, "stuA");
        StudentAgentScopeResolver.StudentScope scopeB =
                new StudentAgentScopeResolver.StudentScope(202L, "STUDENT", "本人", 30);
        DrivingAgentToolContext ctxA = new DrivingAgentToolContext(
                studentA, new DrivingAgentRequest(1, 30, "", 3), Map.of());
        assertThatThrownBy(() -> collector.collectStudentFacts(
                scopeB, ctxA, mock(StudentProfileTool.class), mock(MockExamStatsTool.class),
                mock(WrongBookTool.class), null, 3_000L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // 2. Role scope mismatch rejection (COACH scope with SCHOOL analysis)
        AgentScope coachScope = new AgentScope(RoleAgentType.COACH_TEACHING, 1L, 10L, "教练10");
        assertThatThrownBy(() -> collector.collectRoleFacts(
                RoleAgentAnalysisType.OPERATIONS_PULSE, coachScope, 30, LocalDateTime.now(),
                mock(RoleAgentFactCollector.class), null, 3_000L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // 3. Concurrent runs across 4 distinct scopes must never cross-leak
        StudentProfileTool profileTool = mock(StudentProfileTool.class);
        MockExamStatsTool examTool = mock(MockExamStatsTool.class);
        WrongBookTool wrongBookTool = mock(WrongBookTool.class);
        when(profileTool.execute(any())).thenAnswer(inv -> {
            DrivingAgentToolContext c = inv.getArgument(0);
            Thread.sleep(20L);
            return new StudentProfileTool.Result(true, "profile-" + c.userId(), "user-" + c.userId());
        });
        when(examTool.execute(any())).thenAnswer(inv -> {
            DrivingAgentToolContext c = inv.getArgument(0);
            Thread.sleep(20L);
            int score = c.userId().intValue() == 101 ? 82 : 95;
            return new MockExamStatsTool.Stats(1, 2, score, score, 50.0,
                    List.of(score), "稳定", List.of(), List.of(), List.of());
        });
        when(wrongBookTool.execute(any())).thenAnswer(inv -> {
            DrivingAgentToolContext c = inv.getArgument(0);
            return new WrongBookTool.Result(1, c.userId().intValue() % 10, 5, List.of(), Map.of(), Map.of());
        });

        LocalDateTime cutoff = LocalDateTime.now();
        CountDownLatch startGate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            Future<DeterministicFactSnapshot.StudentFactsSnapshot> fStu1 = pool.submit(() -> {
                startGate.await();
                SecurityUser u = studentUser(101L, "s1");
                return collector.collectStudentFacts(
                        new StudentAgentScopeResolver.StudentScope(101L, "STUDENT", "s1", 30),
                        new DrivingAgentToolContext(u, new DrivingAgentRequest(1, 30, "", 3), Map.of()),
                        profileTool, examTool, wrongBookTool,
                        new AgentTrajectoryRecorder("student_driving_graph", "STUDENT"), 5_000L);
            });
            Future<DeterministicFactSnapshot.StudentFactsSnapshot> fStu2 = pool.submit(() -> {
                startGate.await();
                SecurityUser u = studentUser(202L, "s2");
                return collector.collectStudentFacts(
                        new StudentAgentScopeResolver.StudentScope(202L, "STUDENT", "s2", 30),
                        new DrivingAgentToolContext(u, new DrivingAgentRequest(1, 30, "", 3), Map.of()),
                        profileTool, examTool, wrongBookTool,
                        new AgentTrajectoryRecorder("student_driving_graph", "STUDENT"), 5_000L);
            });
            Future<DeterministicFactSnapshot.RoleFactsSnapshot> fCoach = pool.submit(() -> {
                startGate.await();
                AgentScope cs = new AgentScope(RoleAgentType.COACH_TEACHING, 1L, 11L, "教练11");
                return collector.collectRoleFacts(
                        RoleAgentAnalysisType.STUDENT_RISK_REVIEW, cs, cutoff,
                        List.of(new DeterministicFactCollector.NamedFactTask("COACH_FACTS", () ->
                                new RoleAgentFactBundle(RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                                        List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                                                "教练11学员", 1, cutoff, null, null, 70, "FAILED", true, cutoff)),
                                        List.of(), List.of(), List.of(), cutoff))),
                        new AgentTrajectoryRecorder("coach_teaching_graph", "COACH"), 5_000L);
            });
            Future<DeterministicFactSnapshot.RoleFactsSnapshot> fSchool = pool.submit(() -> {
                startGate.await();
                AgentScope ss = new AgentScope(RoleAgentType.SCHOOL_OPERATION, 9L, null, "驾校9");
                return collector.collectRoleFacts(
                        RoleAgentAnalysisType.OPERATIONS_PULSE, ss, cutoff,
                        List.of(new DeterministicFactCollector.NamedFactTask("SCHOOL_FACTS", () ->
                                new RoleAgentFactBundle(RoleAgentAnalysisType.OPERATIONS_PULSE,
                                        List.of(),
                                        List.of(new RoleAgentFactRows.CoachLoadRow("驾校9教练", 12, 3, 15, cutoff)),
                                        List.of(), List.of(), cutoff))),
                        new AgentTrajectoryRecorder("school_operation_graph", "SCHOOL"), 5_000L);
            });

            startGate.countDown();

            DeterministicFactSnapshot.StudentFactsSnapshot s1 = fStu1.get(5, TimeUnit.SECONDS);
            DeterministicFactSnapshot.StudentFactsSnapshot s2 = fStu2.get(5, TimeUnit.SECONDS);
            DeterministicFactSnapshot.RoleFactsSnapshot cSnap = fCoach.get(5, TimeUnit.SECONDS);
            DeterministicFactSnapshot.RoleFactsSnapshot scSnap = fSchool.get(5, TimeUnit.SECONDS);

            assertThat(s1.profile().displayName()).isEqualTo("user-101");
            assertThat(s1.examStats().latestScore()).isEqualTo(82);
            assertThat(s2.profile().displayName()).isEqualTo("user-202");
            assertThat(s2.examStats().latestScore()).isEqualTo(95);
            assertThat(cSnap.bundle().studentRisks().get(0).displayName()).isEqualTo("教练11学员");
            assertThat(scSnap.bundle().coachLoads().get(0).displayName()).isEqualTo("驾校9教练");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void degradesGracefullyWhenOptionalStudentToolsFailOrTimeoutWhilePreservingExamStats() {
        SecurityUser student = studentUser(101L, "stu101");
        StudentAgentScopeResolver.StudentScope scope =
                new StudentAgentScopeResolver.StudentScope(101L, "STUDENT", "本人", 30);
        DrivingAgentToolContext ctx = new DrivingAgentToolContext(
                student, new DrivingAgentRequest(1, 30, "", 3), Map.of());

        StudentProfileTool profileTool = mock(StudentProfileTool.class);
        MockExamStatsTool examTool = mock(MockExamStatsTool.class);
        WrongBookTool wrongBookTool = mock(WrongBookTool.class);

        when(profileTool.execute(any())).thenThrow(new RuntimeException("profile db error"));
        when(examTool.execute(any())).thenReturn(new MockExamStatsTool.Stats(
                1, 3, 91.0, 94, 100.0, List.of(90, 89, 94), "上升", List.of(), List.of(), List.of()));
        when(wrongBookTool.execute(any())).thenAnswer(inv -> {
            Thread.sleep(2_000L); // exceeds remainingTimeoutMillis
            return new WrongBookTool.Result(1, 1, 1, List.of(), Map.of(), Map.of());
        });

        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        DeterministicFactSnapshot.StudentFactsSnapshot snapshot = collector.collectStudentFacts(
                scope, ctx, profileTool, examTool, wrongBookTool, recorder, 250L);

        assertThat(snapshot.degraded()).isTrue();
        assertThat(snapshot.examStats()).isNotNull();
        assertThat(snapshot.examStats().examCount()).isEqualTo(3);
        assertThat(snapshot.profile()).isNull();
        assertThat(snapshot.wrongBook()).isNull();
        assertThat(snapshot.caveats()).anyMatch(c -> c.contains("部分事实读取失败"));
        assertThat(snapshot.steps())
                .extracting(DrivingAgentStep::getTool, DrivingAgentStep::getStatus)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(StudentProfileTool.NAME, DrivingAgentStep.Status.FAILED),
                        org.assertj.core.groups.Tuple.tuple(MockExamStatsTool.NAME, DrivingAgentStep.Status.SUCCEEDED),
                        org.assertj.core.groups.Tuple.tuple(WrongBookTool.NAME, DrivingAgentStep.Status.FAILED));

        // Required tool MOCK_EXAM_STATS failure throws controlled 502 TOOL_FAILURE
        MockExamStatsTool failingExamTool = mock(MockExamStatsTool.class);
        when(failingExamTool.execute(any())).thenThrow(new RuntimeException("sql broken"));
        assertThatThrownBy(() -> collector.collectStudentFacts(
                scope, ctx, profileTool, failingExamTool, wrongBookTool, null, 2_000L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("TOOL_FAILURE");
    }

    @Test
    void degradesGracefullyWhenOneRoleTaskFailsAndPropagatesSecurityException() {
        AgentScope schoolScope = new AgentScope(RoleAgentType.SCHOOL_OPERATION, 5L, null, "驾校5");
        LocalDateTime cutoff = LocalDateTime.now();

        List<DeterministicFactCollector.NamedFactTask> partialTasks = List.of(
                new DeterministicFactCollector.NamedFactTask("SCHOOL_FACTS", () -> new RoleAgentFactBundle(
                        RoleAgentAnalysisType.OPERATIONS_PULSE,
                        List.of(),
                        List.of(new RoleAgentFactRows.CoachLoadRow("教练A", 10, 2, 12, cutoff)),
                        List.of(), List.of(), cutoff)),
                new DeterministicFactCollector.NamedFactTask("SCHOOL_COACH_REVIEWS", () -> {
                    throw new RuntimeException("transient read error");
                })
        );

        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("school_operation_graph", "SCHOOL");
        DeterministicFactSnapshot.RoleFactsSnapshot partialSnap = collector.collectRoleFacts(
                RoleAgentAnalysisType.OPERATIONS_PULSE, schoolScope, cutoff, partialTasks, recorder, 3_000L);

        assertThat(partialSnap.degraded()).isTrue();
        assertThat(partialSnap.empty()).isFalse();
        assertThat(partialSnap.bundle().coachLoads()).hasSize(1);
        assertThat(partialSnap.steps()).extracting(AiAgentToolTrace::tool, AiAgentToolTrace::status)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("SCHOOL_FACTS", "SUCCEEDED"),
                        org.assertj.core.groups.Tuple.tuple("SCHOOL_COACH_REVIEWS", "FAILED"));

        // SecurityException must propagate (never swallowed as partial!)
        List<DeterministicFactCollector.NamedFactTask> authTasks = List.of(
                new DeterministicFactCollector.NamedFactTask("SCHOOL_FACTS", () -> {
                    throw new SecurityException("cross-school access denied");
                })
        );
        assertThatThrownBy(() -> collector.collectRoleFacts(
                RoleAgentAnalysisType.OPERATIONS_PULSE, schoolScope, cutoff, authTasks, null, 3_000L))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("cross-school");
    }

    private static <T> T trackConcurrency(AtomicInteger active, AtomicInteger peak, long sleepMs, T result) {
        int current = active.incrementAndGet();
        peak.accumulateAndGet(current, Math::max);
        try {
            if (sleepMs > 0) {
                Thread.sleep(sleepMs);
            }
            return result;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("interrupted", ex);
        } finally {
            active.decrementAndGet();
        }
    }

    private static SecurityUser studentUser(Long id, String username) {
        return new SecurityUser(id, username, "pwd", "STUDENT", null, true);
    }
}
