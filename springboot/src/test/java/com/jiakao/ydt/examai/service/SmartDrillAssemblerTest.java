package com.jiakao.ydt.examai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.controller.MockExamController;
import com.jiakao.ydt.dto.MockAnswerCheckRequest;
import com.jiakao.ydt.dto.MockStartRequest;
import com.jiakao.ydt.dto.MockStartResponse;
import com.jiakao.ydt.dto.MockSubmitRequest;
import com.jiakao.ydt.dto.QuestionExamVO;
import com.jiakao.ydt.entity.BizMockExamSession;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizQuestionAction;
import com.jiakao.ydt.entity.BizWrongBook;
import com.jiakao.ydt.examai.config.ExamAiProperties;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizMockExamSessionMapper;
import com.jiakao.ydt.mapper.BizQuestionActionMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.MockExamService;
import com.jiakao.ydt.service.QuestionQueryService;
import com.jiakao.ydt.service.UserDisplayService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SmartDrillAssemblerTest {

    @Test
    void assembles404020WeightedBucketsWithTagsAndReasons() {
        BizWrongBookMapper wrongBookMapper = mock(BizWrongBookMapper.class);
        BizQuestionActionMapper actionMapper = mock(BizQuestionActionMapper.class);
        QuestionQueryService queryService = mock(QuestionQueryService.class);
        ExamAiProperties examAi = new ExamAiProperties();
        AiRagProperties aiRag = new AiRagProperties();
        aiRag.setEnabled(false);
        QuestionSimilarityService similarity = new QuestionSimilarityService(
                aiRag, new RagProperties(), examAi, queryService, null, null, Clock.systemUTC());

        List<BizQuestion> pool = samplePool(20);
        when(queryService.listBySubject(1)).thenReturn(pool);

        LocalDateTime now = LocalDateTime.of(2026, 12, 26, 12, 0);
        Clock fixedClock = Clock.fixed(now.toInstant(ZoneOffset.UTC), ZoneOffset.UTC);

        // Wrong questions: 1..6 with varying wrongTimes & age
        List<BizWrongBook> wrongs = List.of(
                wrong(100L, 1L, 5, now.minusDays(20)),
                wrong(100L, 2L, 3, now.minusDays(10)),
                wrong(100L, 3L, 2, now.minusDays(5)),
                wrong(100L, 4L, 1, now.minusDays(1)),
                wrong(100L, 5L, 4, now.minusDays(15)),
                wrong(100L, 6L, 1, now.minusDays(2))
        );
        when(wrongBookMapper.selectList(any())).thenReturn(wrongs);

        BizQuestionAction marked = new BizQuestionAction();
        marked.setUserId(100L);
        marked.setQuestionId(18L);
        marked.setMarked(true);
        marked.setFavorite(false);
        when(actionMapper.selectList(any())).thenReturn(List.of(marked));

        SmartDrillAssembler assembler = new SmartDrillAssembler(
                wrongBookMapper, actionMapper, similarity, examAi, fixedClock);

        MockStartRequest req = new MockStartRequest();
        req.setSubject(1);
        req.setMode("SMART_DRILL");
        req.setQuestionCount(10);

        SmartDrillAssembler.SmartDrillSelection selection = assembler.assemble(100L, req, pool, false);

        assertThat(selection.items()).hasSize(10);
        assertThat(selection.items()).allSatisfy(vo -> {
            assertThat(vo.getDrillTag()).isNotBlank();
            assertThat(vo.getDrillReason()).isNotBlank();
        });
        assertThat(selection.items()).extracting(QuestionExamVO::getId).doesNotHaveDuplicates();
        // High weight wrong question 1L (5 times, 20 days ago) must be selected as 高频错题
        assertThat(selection.items()).anySatisfy(vo -> {
            assertThat(vo.getId()).isEqualTo(1L);
            assertThat(vo.getDrillTag()).isEqualTo("高频错题");
            assertThat(vo.getDrillReason()).contains("曾错 5 次");
        });
        // Similar variant bucket present and distinct from wrong book
        assertThat(selection.items()).anyMatch(vo -> "相似变体".equals(vo.getDrillTag()));
        // Marked question 18L included in bucket 3
        assertThat(selection.items()).anySatisfy(vo -> {
            assertThat(vo.getId()).isEqualTo(18L);
            assertThat(vo.getDrillTag()).isEqualTo("标记重点");
        });
        assertThat(selection.plan()).isNotNull();
        assertThat(selection.plan().strategyLabel()).isNotBlank();
        assertThat(selection.plan().vectorEngineUsed()).isFalse();
        assertThat(selection.plan().bucketCounts()).isNotEmpty();
    }

    @Test
    void seedQuestionIdsModeBuilds6040SimilarAndRetrySet() {
        BizWrongBookMapper wrongBookMapper = mock(BizWrongBookMapper.class);
        BizQuestionActionMapper actionMapper = mock(BizQuestionActionMapper.class);
        QuestionQueryService queryService = mock(QuestionQueryService.class);
        ExamAiProperties examAi = new ExamAiProperties();
        AiRagProperties aiRag = new AiRagProperties();
        aiRag.setEnabled(false);
        QuestionSimilarityService similarity = new QuestionSimilarityService(
                aiRag, new RagProperties(), examAi, queryService, null, null, Clock.systemUTC());

        List<BizQuestion> pool = samplePool(15);
        SmartDrillAssembler assembler = new SmartDrillAssembler(
                wrongBookMapper, actionMapper, similarity, examAi, Clock.systemUTC());

        MockStartRequest req = new MockStartRequest();
        req.setSubject(1);
        req.setMode("SMART_DRILL");
        req.setQuestionCount(10);
        req.setSeedQuestionIds(List.of(1L, 2L, 3L, 4L));

        SmartDrillAssembler.SmartDrillSelection selection = assembler.assemble(null, req, pool, false);

        assertThat(selection.items()).hasSize(10);
        long similarCount = selection.items().stream().filter(v -> "相似变体".equals(v.getDrillTag())).count();
        long retryCount = selection.items().stream().filter(v -> "失分重练".equals(v.getDrillTag())).count();
        assertThat(similarCount).isEqualTo(6);
        assertThat(retryCount).isEqualTo(4);
        assertThat(selection.plan().vectorEngineUsed()).isFalse();
    }

    @Test
    void zeroWrongBookColdStartReturnsBalancedBaselineSelectionWithoutError() {
        BizWrongBookMapper wrongBookMapper = mock(BizWrongBookMapper.class);
        BizQuestionActionMapper actionMapper = mock(BizQuestionActionMapper.class);
        QuestionQueryService queryService = mock(QuestionQueryService.class);
        ExamAiProperties examAi = new ExamAiProperties();
        AiRagProperties aiRag = new AiRagProperties();
        aiRag.setEnabled(false);
        QuestionSimilarityService similarity = new QuestionSimilarityService(
                aiRag, new RagProperties(), examAi, queryService, null, null, Clock.systemUTC());

        when(wrongBookMapper.selectList(any())).thenReturn(List.of());
        when(actionMapper.selectList(any())).thenReturn(List.of());

        List<BizQuestion> pool = samplePool(15);
        SmartDrillAssembler assembler = new SmartDrillAssembler(
                wrongBookMapper, actionMapper, similarity, examAi, Clock.systemUTC());

        MockStartRequest req = new MockStartRequest();
        req.setSubject(1);
        req.setMode("SMART_DRILL");
        req.setQuestionCount(10);
        req.setChapter("高速");

        SmartDrillAssembler.SmartDrillSelection selection = assembler.assemble(200L, req, pool, false);

        assertThat(selection.items()).hasSize(10);
        assertThat(selection.items()).allMatch(vo -> "摸底精选".equals(vo.getDrillTag()));
        assertThat(selection.plan().focusChapters()).contains("高速公路");
    }

    @Test
    void mockExamServiceSupportsSmartDrillCheckRejectsInvalidCombosAndRetainsSubmittedGuest30Min() throws Exception {
        QuestionQueryService queryService = mock(QuestionQueryService.class);
        BizMockExamMapper mockExamMapper = mock(BizMockExamMapper.class);
        BizWrongBookMapper wrongBookMapper = mock(BizWrongBookMapper.class);
        BizQuestionActionMapper actionMapper = mock(BizQuestionActionMapper.class);
        BizMockExamSessionMapper sessionMapper = mock(BizMockExamSessionMapper.class);

        List<BizQuestion> pool = samplePool(60);
        Map<Long, BizQuestion> poolMap = pool.stream().collect(Collectors.toMap(BizQuestion::getId, q -> q));
        when(queryService.listBySubject(1)).thenReturn(pool);
        when(queryService.mapByIds(any())).thenReturn(poolMap);
        when(wrongBookMapper.selectList(any())).thenReturn(List.of());
        when(actionMapper.selectList(any())).thenReturn(List.of());
        when(sessionMapper.insert(any())).thenAnswer(inv -> {
            BizMockExamSession s = inv.getArgument(0);
            s.setId(99L);
            return 1;
        });

        AtomicReference<Instant> clockNow = new AtomicReference<>(Instant.parse("2026-12-26T00:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return clockNow.get();
            }
        };

        ExamAiProperties examAi = new ExamAiProperties();
        AiRagProperties aiRag = new AiRagProperties();
        aiRag.setEnabled(false);
        QuestionSimilarityService similarity = new QuestionSimilarityService(
                aiRag, new RagProperties(), examAi, queryService, null, null, mutableClock);
        SmartDrillAssembler assembler = new SmartDrillAssembler(
                wrongBookMapper, actionMapper, similarity, examAi, mutableClock);

        MockExamService service = new MockExamService(
                queryService, mockExamMapper, wrongBookMapper,
                mock(SysCoachMapper.class), mock(SysStudentMapper.class),
                sessionMapper, new ObjectMapper(), actionMapper, null, assembler, mutableClock);

        // 1. wrongBook + SMART_DRILL rejected
        MockStartRequest invalidCombo = new MockStartRequest();
        invalidCombo.setSubject(1);
        invalidCombo.setMode("SMART_DRILL");
        invalidCombo.setWrongBook(true);
        assertThatThrownBy(() -> service.start(100L, invalidCombo))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("EXAM_MODE_INVALID");

        // 2. Guest SMART_DRILL without seedQuestionIds rejected
        MockStartRequest guestNoSeed = new MockStartRequest();
        guestNoSeed.setSubject(1);
        guestNoSeed.setMode("SMART_DRILL");
        assertThatThrownBy(() -> service.start(null, guestNoSeed))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("EXAM_FORBIDDEN");

        // 3. Student SMART_DRILL clamps questionCount > 50 to 50 and check() allows SMART_DRILL
        MockStartRequest clampReq = new MockStartRequest();
        clampReq.setSubject(1);
        clampReq.setMode("SMART_DRILL");
        clampReq.setQuestionCount(80);
        MockStartResponse started = service.start(100L, clampReq);

        assertThat(started.getQuestions()).hasSize(50);
        assertThat(started.getDrillPlan()).isNotNull();
        ArgumentCaptor<BizMockExamSession> sessionCaptor = ArgumentCaptor.forClass(BizMockExamSession.class);
        verify(sessionMapper).insert(sessionCaptor.capture());
        assertThat(sessionCaptor.getValue().getMode()).isEqualTo("SMART_DRILL");

        when(sessionMapper.selectOne(any())).thenReturn(sessionCaptor.getValue());
        MockAnswerCheckRequest checkReq = new MockAnswerCheckRequest();
        checkReq.setSessionId(started.getSessionId());
        checkReq.setSubject(1);
        checkReq.setQuestionId(started.getQuestions().get(0).getId());
        checkReq.setUserAnswer("A");
        var checked = service.check(100L, checkReq);
        assertThat(checked.isCorrect()).isTrue();

        // 4. Non-SMART_DRILL serialization omits drillPlan/drillTag/drillReason
        MockStartRequest normalReq = new MockStartRequest();
        normalReq.setSubject(1);
        normalReq.setMode("RANDOM");
        normalReq.setQuestionCount(5);
        MockStartResponse normalResp = service.start(null, normalReq);
        String normalJson = new ObjectMapper().findAndRegisterModules().writeValueAsString(normalResp);
        assertThat(normalJson)
                .doesNotContain("drillPlan")
                .doesNotContain("drillTag")
                .doesNotContain("drillReason");

        // 5. Guest submits at minute 44 -> still retained at minute 69 (25 min after submit), purged after minute 75
        clockNow.set(clockNow.get().plusSeconds(44 * 60));
        MockSubmitRequest submitReq = new MockSubmitRequest();
        submitReq.setSessionId(normalResp.getSessionId());
        submitReq.setSubject(1);
        submitReq.setDurationSec(44 * 60);
        submitReq.setAnswers(normalResp.getQuestions().stream().map(q -> {
            MockSubmitRequest.AnswerItem item = new MockSubmitRequest.AnswerItem();
            item.setQuestionId(q.getId());
            item.setUserAnswer("A");
            return item;
        }).toList());
        service.submitGuest(submitReq);

        // 25 minutes after submit (t = 69 min, well past original 45m + 5m = 50m!)
        clockNow.set(clockNow.get().plusSeconds(25 * 60));
        MockExamService.SubmittedGuestSession retained = service.loadSubmittedGuestSession(normalResp.getSessionId());
        assertThat(retained.subject()).isEqualTo(1);
        assertThat(retained.questionIds()).hasSize(5);

        // 31 minutes after submit (t = 75 min) -> purged
        clockNow.set(clockNow.get().plusSeconds(6 * 60));
        assertThatThrownBy(() -> service.loadSubmittedGuestSession(normalResp.getSessionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("EXAM_SESSION_NOT_FOUND");
    }

    @Test
    void mockExamControllerExposesNormalizedChaptersAndRateLimitsPublicSmartDrill() throws Exception {
        MockExamService mockExamService = mock(MockExamService.class);
        UserDisplayService userDisplayService = mock(UserDisplayService.class);
        QuestionQueryService questionQueryService = mock(QuestionQueryService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);

        when(questionQueryService.chapters(1)).thenReturn(List.of("高速", "高速路", "交通标志", "subject", "  "));

        MockExamController controller = new MockExamController(
                mockExamService, userDisplayService, questionQueryService, guard);

        Method chaptersMethod = MockExamController.class.getMethod("chapters", Integer.class);
        assertThat(chaptersMethod.getAnnotation(GetMapping.class).value()).containsExactly("/chapters");
        assertThat(chaptersMethod.getAnnotation(PreAuthorize.class).value()).isEqualTo("hasRole('STUDENT')");

        var result = controller.chapters(1);
        assertThat(result.getData()).containsExactly("交通标志", "高速公路");

        MockStartRequest publicSmartDrill = new MockStartRequest();
        publicSmartDrill.setSubject(1);
        publicSmartDrill.setMode("SMART_DRILL");
        publicSmartDrill.setSeedQuestionIds(List.of(1L));
        when(mockExamService.start(null, publicSmartDrill)).thenReturn(new MockStartResponse());

        controller.publicStart(publicSmartDrill);
        verify(guard).checkGuestSmartDrill(any());
        verify(mockExamService).start(null, publicSmartDrill);
    }

    private static List<BizQuestion> samplePool(int count) {
        String[] chapters = {"高速公路", "交通标志", "安全行车", "交通信号"};
        List<BizQuestion> list = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            BizQuestion q = new BizQuestion();
            q.setId((long) i);
            q.setSubject(1);
            q.setQType((i % 3) + 1);
            q.setChapter(chapters[i % chapters.length]);
            q.setTitle(chapters[i % chapters.length] + "模拟测试题干编号" + i + "关于车速与安全距离的规定");
            q.setOptionA("正确选项");
            q.setOptionB("干扰选项");
            q.setAnswer("A");
            q.setAnalysis("解析" + i);
            list.add(q);
        }
        return list;
    }

    private static BizWrongBook wrong(Long userId, Long qId, int times, LocalDateTime lastWrongAt) {
        BizWrongBook w = new BizWrongBook();
        w.setUserId(userId);
        w.setQuestionId(qId);
        w.setWrongTimes(times);
        w.setLastWrongAt(lastWrongAt);
        return w;
    }
}
