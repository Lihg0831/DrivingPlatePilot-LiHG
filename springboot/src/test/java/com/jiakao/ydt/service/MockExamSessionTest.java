package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.MockAnswerCheckRequest;
import com.jiakao.ydt.dto.MockProgressRequest;
import com.jiakao.ydt.dto.MockProgressVO;
import com.jiakao.ydt.dto.MockQuestionActionRequest;
import com.jiakao.ydt.dto.MockStartRequest;
import com.jiakao.ydt.dto.MockSubmitRequest;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizMockExamSession;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizWrongBook;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizMockExamSessionMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.BizQuestionActionMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MockExamSessionTest {

    private QuestionQueryService questionQueryService;
    private BizMockExamMapper mockExamMapper;
    private BizWrongBookMapper wrongBookMapper;
    private BizQuestionActionMapper actionMapper;
    private BizMockExamSessionMapper sessionMapper;
    private MockExamService service;
    private BizMockExamSession session;
    private Map<Long, BizQuestion> questions;

    @BeforeEach
    void setUp() {
        questionQueryService = mock(QuestionQueryService.class);
        mockExamMapper = mock(BizMockExamMapper.class);
        wrongBookMapper = mock(BizWrongBookMapper.class);
        actionMapper = mock(BizQuestionActionMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        sessionMapper = mock(BizMockExamSessionMapper.class);
        service = new MockExamService(questionQueryService, mockExamMapper, wrongBookMapper,
                coachMapper, studentMapper, sessionMapper, new ObjectMapper(), actionMapper);
        BizQuestion first = question(1L, "A");
        BizQuestion second = question(2L, "B");
        questions = Map.of(1L, first, 2L, second);
        when(questionQueryService.listBySubject(1)).thenReturn(List.of(first, second));
        when(questionQueryService.mapByIds(any())).thenReturn(questions);
        when(sessionMapper.insert(any())).thenAnswer(invocation -> {
            BizMockExamSession inserted = invocation.getArgument(0);
            inserted.setId(1L);
            return 1;
        });
        when(mockExamMapper.insert(any(BizMockExam.class))).thenReturn(1);
    }

    @Test
    void validSessionCanBeSubmittedOnlyOnce() {
        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("RANDOM");
        start.setQuestionCount(2);
        var started = service.start(501L, start);
        session = capturedSession();
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        when(sessionMapper.markSubmittedIfActive(any(), any(), any())).thenReturn(1);

        MockSubmitRequest submit = submit(started.getSessionId(), 1L, "A", 2L, "B");
        var result = service.submit(501L, submit);

        assertThat(result.getCorrectCount()).isEqualTo(2);
        assertThat(result.getDetailJson())
                .contains("\"analysis\":\"设置的解析\"", "\"chapter\":\"交通标志\"");
        var resultVo = service.toResultVo(result);
        assertThat(resultVo.getDetails()).hasSize(2);
        assertThat(resultVo.getDetails().get(0).getQuestionId()).isEqualTo(1L);
        assertThat(resultVo.getDetails().get(0).getUserAnswer()).isEqualTo("A");
        assertThat(resultVo.getDetails().get(0).getCorrect()).isTrue();
        assertThat(resultVo.getDetails().get(0).getAnalysis()).isEqualTo("设置的解析");
        assertThat(resultVo.getDetails().get(0).getChapter()).isEqualTo("交通标志");
        verify(sessionMapper).markSubmittedIfActive(any(), any(), any());
    }

    @Test
    void guestStartReturnsATokenWithoutPersistingASession() {
        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("RANDOM");
        start.setQuestionCount(2);

        var started = service.start(null, start);

        assertThat(started.getSessionId()).isNotBlank();
        assertThat(started.getQuestions()).hasSize(2);
        verify(sessionMapper, never()).insert(any(BizMockExamSession.class));
    }

    @Test
    void guestCanSubmitOnceAndRepeatedSubmissionReturnsStableStateErrorWithoutSessionWrites() {
        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("RANDOM");
        start.setQuestionCount(2);
        var started = service.start(null, start);
        MockSubmitRequest request = submit(started.getSessionId(), 1L, "A", 2L, "B");

        var result = service.submitGuest(request);

        assertThat(result.getId()).isNull();
        assertThat(result.getCorrectCount()).isEqualTo(2);
        assertThatThrownBy(() -> service.submitGuest(request))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_STATE_INVALID:");
                });
        verify(sessionMapper, never()).insert(any(BizMockExamSession.class));
        verify(sessionMapper, never()).selectOne(any(LambdaQueryWrapper.class));
        verify(sessionMapper, never()).markSubmittedIfActive(any(), any(), any());
        verify(sessionMapper, never()).markExpiredIfActive(any(), any());
    }

    @Test
    void subjectFourStartUsesTheSubjectFourPoolAndKeepsTheSessionSubject() {
        BizQuestion first = question(41L, "A", 4);
        BizQuestion second = question(42L, "B", 4);
        when(questionQueryService.listBySubject(4)).thenReturn(List.of(first, second));

        MockStartRequest start = new MockStartRequest();
        start.setSubject(4);
        start.setMode("RANDOM");
        start.setQuestionCount(10);

        var started = service.start(501L, start);

        assertThat(started.getQuestions()).extracting("id").hasSize(2);
        assertThat(capturedSession().getSubject()).isEqualTo(4);
        verify(questionQueryService).listBySubject(4);
        verify(questionQueryService, never()).listBySubject(1);
    }

    @Test
    void subjectFourSimulationUsesItsFiftyQuestionCapacity() {
        List<BizQuestion> subjectFourQuestions = IntStream.rangeClosed(1, 50)
                .mapToObj(id -> question((long) id + 400, "A", 4))
                .toList();
        when(questionQueryService.listBySubject(4)).thenReturn(subjectFourQuestions);

        MockStartRequest start = new MockStartRequest();
        start.setSubject(4);
        start.setMode("SIMULATION");
        start.setQuestionCount(5);

        var started = service.start(501L, start);

        assertThat(started.getQuestions()).hasSize(50);
    }

    @Test
    void subjectOneSimulationUsesItsHundredQuestionCapacity() {
        List<BizQuestion> subjectOneQuestions = IntStream.rangeClosed(1, 100)
                .mapToObj(id -> question((long) id + 1000, "A", 1))
                .toList();
        when(questionQueryService.listBySubject(1)).thenReturn(subjectOneQuestions);

        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("SIMULATION");
        start.setQuestionCount(5);

        var started = service.start(501L, start);

        assertThat(started.getQuestions()).hasSize(100);
    }

    @Test
    void subjectOneSimulationRejectsAQuestionPoolThatCannotReachOneHundredQuestions() {
        List<BizQuestion> subjectOneQuestions = IntStream.rangeClosed(1, 99)
                .mapToObj(id -> question((long) id + 1000, "A", 1))
                .toList();
        when(questionQueryService.listBySubject(1)).thenReturn(subjectOneQuestions);

        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("SIMULATION");

        assertThatThrownBy(() -> service.start(501L, start))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage())
                            .isEqualTo("EXAM_QUESTION_COUNT_INVALID: 题库题目数量不足，无法开始模拟考试");
                });
        verify(sessionMapper, never()).insert(any());
    }

    @Test
    void randomStartBoundsRequestedCountToTheAvailableSubjectFourQuestions() {
        BizQuestion first = question(41L, "A", 4);
        BizQuestion second = question(42L, "B", 4);
        when(questionQueryService.listBySubject(4)).thenReturn(List.of(first, second));

        MockStartRequest start = new MockStartRequest();
        start.setSubject(4);
        start.setMode("RANDOM");
        start.setQuestionCount(10);

        assertThat(service.start(501L, start).getQuestions()).hasSize(2);
    }

    @Test
    void sequentialStartAtTheLastQuestionReturnsTheLastQuestion() {
        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("SEQUENTIAL");
        start.setStartQuestionNo(2);
        start.setQuestionCount(5);

        assertThat(service.start(501L, start).getQuestions())
                .extracting("id")
                .containsExactly(2L);
    }

    @Test
    void sequentialStartPastTheQuestionPoolIsRejected() {
        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("SEQUENTIAL");
        start.setStartQuestionNo(3);
        start.setQuestionCount(5);

        assertThatThrownBy(() -> service.start(501L, start))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_QUESTION_COUNT_INVALID:");
                });
        verify(sessionMapper, never()).insert(any());
    }

    @Test
    void simulationRejectsASubjectFourPoolThatCannotReachFiftyQuestions() {
        List<BizQuestion> subjectFourQuestions = IntStream.rangeClosed(1, 49)
                .mapToObj(id -> question((long) id + 400, "A", 4))
                .toList();
        when(questionQueryService.listBySubject(4)).thenReturn(subjectFourQuestions);

        MockStartRequest start = new MockStartRequest();
        start.setSubject(4);
        start.setMode("SIMULATION");

        assertThatThrownBy(() -> service.start(501L, start))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage())
                            .isEqualTo("EXAM_QUESTION_COUNT_INVALID: 题库题目数量不足，无法开始模拟考试");
                });
    }

    @Test
    void emptySubjectPoolsReturnStableSubjectSpecificErrors() {
        MockStartRequest subjectOne = new MockStartRequest();
        subjectOne.setSubject(1);
        when(questionQueryService.listBySubject(1)).thenReturn(List.of());

        assertThatThrownBy(() -> service.start(501L, subjectOne))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage())
                            .isEqualTo("EXAM_QUESTION_POOL_EMPTY: 科目一题库暂无可用题目");
                });

        MockStartRequest subjectFour = new MockStartRequest();
        subjectFour.setSubject(4);
        when(questionQueryService.listBySubject(4)).thenReturn(List.of());

        assertThatThrownBy(() -> service.start(501L, subjectFour))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage())
                            .isEqualTo("EXAM_QUESTION_POOL_EMPTY: 科目四题库暂无可用题目");
                });
        verify(sessionMapper, never()).insert(any());
    }

    @Test
    void emptyWrongBookSelectionReturnsItsOwnStableError() {
        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("RANDOM");
        start.setQuestionCount(5);
        start.setWrongBook(true);
        BizWrongBook unrelatedQuestion = new BizWrongBook();
        unrelatedQuestion.setUserId(501L);
        unrelatedQuestion.setQuestionId(999L);
        when(wrongBookMapper.selectList(any())).thenReturn(List.of(unrelatedQuestion));

        assertThatThrownBy(() -> service.start(501L, start))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage())
                            .isEqualTo("EXAM_WRONG_BOOK_EMPTY: 当前科目暂无可用错题");
                });
        verify(sessionMapper, never()).insert(any());
    }

    @Test
    void startMapsSessionPersistenceExceptionsToAStableError() {
        doThrow(new RuntimeException("database unavailable"))
                .when(sessionMapper).insert(any(BizMockExamSession.class));

        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("RANDOM");
        start.setQuestionCount(2);

        assertThatThrownBy(() -> service.start(501L, start))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_PERSIST_FAILED:");
                });
    }

    @Test
    void startMapsQuestionPoolQueryExceptionsToAStableError() {
        when(questionQueryService.listBySubject(1))
                .thenThrow(new RuntimeException("database unavailable"));

        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("RANDOM");
        start.setQuestionCount(2);

        assertThatThrownBy(() -> service.start(501L, start))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_PERSIST_FAILED:");
                });
    }

    @Test
    void startMapsQuestionActionQueryExceptionsToAStableError() {
        when(actionMapper.selectByUserAndQuestionIds(eq(501L), any()))
                .thenThrow(new RuntimeException("database unavailable"));

        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("RANDOM");
        start.setQuestionCount(2);

        assertThatThrownBy(() -> service.start(501L, start))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_PERSIST_FAILED:");
                });
    }

    @Test
    void startMapsWrongBookQueryExceptionsToAStableError() {
        when(wrongBookMapper.selectList(any()))
                .thenThrow(new RuntimeException("database unavailable"));
        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("RANDOM");
        start.setQuestionCount(2);
        start.setWrongBook(true);

        assertThatThrownBy(() -> service.start(501L, start))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_PERSIST_FAILED:");
                });
    }

    @Test
    void everyMockExamActionRejectsAnUnsupportedSubjectWithTheStableError() {
        MockStartRequest start = new MockStartRequest();
        start.setSubject(2);
        assertInvalidSubject(() -> service.start(501L, start));

        MockAnswerCheckRequest check = checkRequest("invalid-subject", 2, 1L, "A");
        assertInvalidSubject(() -> service.check(501L, check));

        MockProgressRequest progress = new MockProgressRequest();
        progress.setSessionId("invalid-subject");
        progress.setSubject(2);
        progress.setAnswers(List.of(progressAnswer(1L, "A")));
        assertInvalidSubject(() -> service.progress(501L, progress));

        MockSubmitRequest submit = submit("invalid-subject", 1L, "A", 2L, "B");
        submit.setSubject(2);
        assertInvalidSubject(() -> service.submit(501L, submit));

        MockQuestionActionRequest action = new MockQuestionActionRequest(
                "invalid-subject", 2, 1L, true, false);
        assertInvalidSubject(() -> service.updateAction(501L, action));
    }

    @Test
    void subjectFourAnswerCheckAllowsTheOwner() {
        BizQuestion subjectFourQuestion = question(41L, "A", 4);
        session = activeSession("subject-four-owner", 501L, 4, List.of(41L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        when(questionQueryService.mapByIds(any())).thenReturn(Map.of(41L, subjectFourQuestion));

        var result = service.check(501L, checkRequest("subject-four-owner", 4, 41L, "A"));

        assertThat(result.isCorrect()).isTrue();
    }

    @Test
    void subjectFourSupportsCheckProgressAndSubmitForTheSameSession() {
        BizQuestion first = question(41L, "A", 4);
        BizQuestion second = question(42L, "B", 4);
        when(questionQueryService.listBySubject(4)).thenReturn(List.of(first, second));
        when(questionQueryService.mapByIds(any())).thenReturn(Map.of(41L, first, 42L, second));

        MockStartRequest start = new MockStartRequest();
        start.setSubject(4);
        start.setMode("RANDOM");
        start.setQuestionCount(2);
        var started = service.start(501L, start);
        session = capturedSession();
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        when(sessionMapper.markSubmittedIfActive(any(), any(), any())).thenReturn(1);

        var checked = service.check(501L, checkRequest(started.getSessionId(), 4, 41L, "A"));
        MockProgressRequest progress = new MockProgressRequest();
        progress.setSessionId(started.getSessionId());
        progress.setSubject(4);
        progress.setAnswers(List.of(progressAnswer(41L, "A"), progressAnswer(42L, "B")));
        MockProgressVO progressed = service.progress(501L, progress);
        BizMockExam submitted = service.submit(501L,
                submit(4, started.getSessionId(), 41L, "A", 42L, "B"));

        assertThat(checked.isCorrect()).isTrue();
        assertThat(progressed.getWrongCount()).isZero();
        assertThat(submitted.getSubject()).isEqualTo(4);
        assertThat(submitted.getTotalCount()).isEqualTo(2);
        assertThat(submitted.getCorrectCount()).isEqualTo(2);
    }

    @Test
    void subjectFourAnswerCheckRejectsAnotherOwner() {
        session = activeSession("subject-four-other-owner", 502L, 4, List.of(41L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);

        assertThatThrownBy(() -> service.check(501L,
                checkRequest("subject-four-other-owner", 4, 41L, "A")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(403);
                    assertThat(error.getMessage()).startsWith("EXAM_FORBIDDEN:");
                });
        verify(questionQueryService, never()).mapByIds(any());
    }

    @Test
    void publicAnswerCheckDoesNotPersistOrRequireStudentOwnership() {
        BizQuestion subjectFourQuestion = question(41L, "A", 4);
        when(questionQueryService.listBySubject(4)).thenReturn(List.of(subjectFourQuestion));
        when(questionQueryService.mapByIds(any())).thenReturn(Map.of(41L, subjectFourQuestion));

        MockStartRequest start = new MockStartRequest();
        start.setSubject(4);
        start.setMode("RANDOM");
        start.setQuestionCount(1);
        String sessionId = service.start(null, start).getSessionId();

        var result = service.check(null, checkRequest(sessionId, 4, 41L, "A"));

        assertThat(result.isCorrect()).isTrue();
        verify(sessionMapper, never()).markSubmittedIfActive(any(), any(), any());
        verify(sessionMapper, never()).markExpiredIfActive(any(), any());
        verify(mockExamMapper, never()).insert(any(BizMockExam.class));
        verify(wrongBookMapper, never()).upsertWrongBook(any(), any(), any(), any(), any());
    }

    @Test
    void missingSessionUsesStableSessionNotFoundError() {
        assertThatThrownBy(() -> service.check(501L, checkRequest("missing", 1, 1L, "A")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_SESSION_NOT_FOUND:");
                });
    }

    @Test
    void malformedSessionSnapshotUsesStableSessionInvalidError() {
        session = activeSession("malformed-snapshot", 501L, List.of(1L));
        session.setQuestionIdsJson("{bad");
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);

        assertThatThrownBy(() -> service.check(501L,
                checkRequest("malformed-snapshot", 1, 1L, "A")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_SESSION_INVALID:");
                });
    }

    @Test
    void answerCheckUsesStableQuestionNotFoundErrorWhenSnapshotQuestionWasDeleted() {
        session = activeSession("deleted-question", 501L, List.of(1L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        when(questionQueryService.mapByIds(any())).thenReturn(Map.of());

        assertThatThrownBy(() -> service.check(501L,
                checkRequest("deleted-question", 1, 1L, "A")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_QUESTION_NOT_FOUND:");
                });
    }

    @Test
    void sessionLookupExceptionsUseAStablePersistenceError() {
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class)))
                .thenThrow(new RuntimeException("database unavailable"));

        assertThatThrownBy(() -> service.check(501L, checkRequest("lookup-failure", 1, 1L, "A")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_PERSIST_FAILED:");
                });
    }

    @Test
    void answerQuestionQueryExceptionsUseAStablePersistenceError() {
        session = activeSession("question-query-failure", 501L, List.of(1L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        when(questionQueryService.mapByIds(any()))
                .thenThrow(new RuntimeException("database unavailable"));

        assertThatThrownBy(() -> service.check(501L,
                checkRequest("question-query-failure", 1, 1L, "A")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_PERSIST_FAILED:");
                });
    }

    @Test
    void guestSubmissionUsesTheInMemorySessionAndDoesNotPersistAnExamOrWrongBook() {
        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("RANDOM");
        start.setQuestionCount(2);
        var started = service.start(null, start);

        var result = service.submitGuest(submit(started.getSessionId(), 1L, "A", 2L, "B"));

        assertThat(result.getId()).isNull();
        verify(sessionMapper, never()).insert(any(BizMockExamSession.class));
        verify(sessionMapper, never()).selectOne(any(LambdaQueryWrapper.class));
        verify(sessionMapper, never()).markSubmittedIfActive(any(), any(), any());
        verify(mockExamMapper, never()).insert(any(BizMockExam.class));
        verify(wrongBookMapper, never()).upsertWrongBook(any(), any(), any(), any(), any());
    }

    @Test
    void progressCalculatesWrongAnswersFromTheSessionSnapshot() {
        session = activeSession("progress", 501L, List.of(1L, 2L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        MockProgressRequest request = new MockProgressRequest();
        request.setSessionId("progress");
        request.setSubject(1);
        request.setAnswers(List.of(progressAnswer(1L, "B"), progressAnswer(2L, "B")));

        MockProgressVO result = service.progress(501L, request);

        assertThat(result.getWrongCount()).isEqualTo(1);
        assertThat(result.getMaxWrong()).isEqualTo(10);
        assertThat(result.isFailed()).isFalse();
    }

    @Test
    void progressRejectsEmptyAnswersWithStableAnswerError() {
        session = activeSession("empty-progress", 501L, List.of(1L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        MockProgressRequest request = new MockProgressRequest();
        request.setSessionId("empty-progress");
        request.setSubject(1);
        request.setAnswers(List.of());

        assertThatThrownBy(() -> service.progress(501L, request))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_ANSWER_INVALID:");
                });
    }

    @Test
    void progressRejectsAnExpiredSessionWithStableStateError() {
        session = activeSession("expired-progress", 501L, List.of(1L));
        session.setExpiresAt(java.time.LocalDateTime.now().minusSeconds(1));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        MockProgressRequest request = new MockProgressRequest();
        request.setSessionId("expired-progress");
        request.setSubject(1);
        request.setAnswers(List.of(progressAnswer(1L, "A")));

        assertThatThrownBy(() -> service.progress(501L, request))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_STATE_INVALID:");
                });
        verify(sessionMapper).markExpiredIfActive(any(), any());
    }

    @Test
    void expiredSessionMarkingExceptionsUseAStablePersistenceError() {
        session = activeSession("expired-mark-failure", 501L, List.of(1L));
        session.setExpiresAt(java.time.LocalDateTime.now().minusSeconds(1));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        doThrow(new RuntimeException("database unavailable"))
                .when(sessionMapper).markExpiredIfActive(any(), any());
        MockProgressRequest request = new MockProgressRequest();
        request.setSessionId("expired-mark-failure");
        request.setSubject(1);
        request.setAnswers(List.of(progressAnswer(1L, "A")));

        assertThatThrownBy(() -> service.progress(501L, request))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_PERSIST_FAILED:");
                });
    }

    @Test
    void submissionClaimExceptionsUseAStablePersistenceError() {
        session = activeSession("claim-failure", 501L, List.of(1L, 2L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        doThrow(new RuntimeException("database unavailable"))
                .when(sessionMapper).markSubmittedIfActive(any(), any(), any());

        assertThatThrownBy(() -> service.submit(501L,
                submit("claim-failure", 1L, "A", 2L, "B")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_PERSIST_FAILED:");
                });
    }

    @Test
    void updateActionMapsPersistenceExceptionsToAStableError() {
        session = activeSession("action-failure", 501L, List.of(1L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        when(actionMapper.upsertState(any(), any(), anyBoolean(), anyBoolean(), any()))
                .thenThrow(new RuntimeException("database unavailable"));
        MockQuestionActionRequest request = new MockQuestionActionRequest(
                "action-failure", 1, 1L, true, false);

        assertThatThrownBy(() -> service.updateAction(501L, request))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_ACTION_SAVE_FAILED:");
                });
    }

    @Test
    void updateActionPreservesAnExistingBusinessErrorFromTheActionMapper() {
        session = activeSession("action-business-error", 501L, List.of(1L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        when(actionMapper.upsertState(any(), any(), anyBoolean(), anyBoolean(), any()))
                .thenThrow(new BusinessException(409, "EXAM_ACTION_CONFLICT: 动作已锁定"));
        MockQuestionActionRequest request = new MockQuestionActionRequest(
                "action-business-error", 1, 1L, true, false);

        assertThatThrownBy(() -> service.updateAction(501L, request))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(409);
                    assertThat(error.getMessage()).isEqualTo("EXAM_ACTION_CONFLICT: 动作已锁定");
                });
    }

    @Test
    void practiceStartDoesNotExposeAnswerOrAnalysisAndCheckReturnsTheAnswerExplanation() {
        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("RANDOM");
        start.setQuestionCount(2);

        var started = service.start(501L, start);
        ObjectMapper json = new ObjectMapper();
        started.getQuestions().forEach(question -> {
            var node = json.valueToTree(question);
            assertThat(node.has("answer")).isFalse();
            assertThat(node.has("analysis")).isFalse();
        });

        session = capturedSession();
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        var result = service.check(501L, checkRequest(started.getSessionId(), 1, 1L, "A"));

        assertThat(result.getQuestionId()).isEqualTo(1L);
        assertThat(result.getUserAnswer()).isEqualTo("A");
        assertThat(result.isCorrect()).isTrue();
        assertThat(result.getCorrectAnswer()).isEqualTo("A");
        assertThat(result.getAnalysis()).isEqualTo("设置的解析");
        assertThat(result.getChapter()).isEqualTo("交通标志");
        verify(sessionMapper, never()).markSubmittedIfActive(any(), any(), any());
    }

    @Test
    void answerCheckDoesNotTreatUnexpectedAnswerCharactersAsCorrect() {
        session = activeSession("invalid-answer", 501L, List.of(1L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);

        var result = service.check(501L, checkRequest("invalid-answer", 1, 1L, "Axyz"));

        assertThat(result.isCorrect()).isFalse();
    }

    @Test
    void simulationSessionCannotUsePracticeAnswerCheck() {
        session = activeSession("simulation", 501L, List.of(1L, 2L));
        session.setMode("SIMULATION");
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);

        assertThatThrownBy(() -> service.check(501L, checkRequest("simulation", 1, 1L, "A")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_MODE_INVALID:");
                });
    }

    @Test
    void startRejectsAnUnknownModeInsteadOfFallingBackToRandom() {
        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("BOGUS");
        start.setQuestionCount(2);

        assertThatThrownBy(() -> service.start(501L, start))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_MODE_INVALID:");
                });
    }

    @Test
    void startRejectsNonPositiveQuestionCountWithStableErrorBeforeLoadingQuestions() {
        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("RANDOM");
        start.setQuestionCount(0);

        assertThatThrownBy(() -> service.start(501L, start))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_QUESTION_COUNT_INVALID:");
                });
        verify(questionQueryService, never()).listBySubject(any());
    }

    @Test
    void wrongBookStartSelectsOnlyCurrentSubjectQuestionsFromTheUsersWrongBook() {
        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("SEQUENTIAL");
        start.setQuestionCount(10);
        start.setWrongBook(true);
        BizWrongBook wrongQuestion = new BizWrongBook();
        wrongQuestion.setUserId(501L);
        wrongQuestion.setQuestionId(2L);
        BizWrongBook otherSubject = new BizWrongBook();
        otherSubject.setUserId(501L);
        otherSubject.setQuestionId(4L);
        when(wrongBookMapper.selectList(any())).thenReturn(List.of(wrongQuestion, otherSubject));

        BizQuestion subjectFourQuestion = question(4L, "D");
        subjectFourQuestion.setSubject(4);
        when(questionQueryService.listBySubject(1)).thenReturn(List.of(questions.get(2L), subjectFourQuestion));

        var started = service.start(501L, start);

        assertThat(started.getQuestions()).extracting("id").containsExactly(2L);
        verify(wrongBookMapper).selectList(any());
    }

    @Test
    void wrongBookStartRejectsGuestsBeforeReadingTheWrongBook() {
        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setWrongBook(true);

        assertThatThrownBy(() -> service.start(null, start))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_FORBIDDEN:");
                });
        verify(wrongBookMapper, never()).selectList(any());
    }

    @Test
    void wrongBookStartRejectsSimulationMode() {
        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("SIMULATION");
        start.setWrongBook(true);

        assertThatThrownBy(() -> service.start(501L, start))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_MODE_INVALID:");
                });
        verify(wrongBookMapper, never()).selectList(any());
    }

    @Test
    void theSameSubmissionCannotBeAcceptedAfterTheSessionWasClaimed() {
        session = activeSession("replay-submit", 501L, List.of(1L, 2L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        when(sessionMapper.markSubmittedIfActive(any(), any(), any())).thenReturn(1, 0);
        MockSubmitRequest request = submit("replay-submit", 1L, "A", 2L, "B");

        service.submit(501L, request);

        assertThatThrownBy(() -> service.submit(501L, request))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_STATE_INVALID:");
                });
    }

    @Test
    void questionOutsideTheSessionSnapshotIsRejectedByAnswerCheck() {
        session = activeSession("snapshot", 501L, List.of(1L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);

        assertThatThrownBy(() -> service.check(501L, checkRequest("snapshot", 1, 2L, "A")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_QUESTION_NOT_IN_SESSION:");
                });
    }

    @Test
    void answerCheckRejectsARequestForTheWrongSubject() {
        session = activeSession("wrong-subject", 501L, List.of(1L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);

        assertThatThrownBy(() -> service.check(501L, checkRequest("wrong-subject", 4, 1L, "A")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_SUBJECT_MISMATCH:");
                });
    }

    @Test
    void answerCheckRejectsARequestFromAnotherUser() {
        session = activeSession("wrong-owner", 502L, List.of(1L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);

        assertThatThrownBy(() -> service.check(501L, checkRequest("wrong-owner", 1, 1L, "A")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(403);
                    assertThat(error.getMessage()).startsWith("EXAM_FORBIDDEN:");
                });
    }

    @Test
    void answerCheckRejectsANonActiveSession() {
        session = activeSession("submitted", 501L, List.of(1L));
        session.setStatus("SUBMITTED");
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);

        assertThatThrownBy(() -> service.check(501L, checkRequest("submitted", 1, 1L, "A")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_STATE_INVALID:");
                });
    }

    @Test
    void answerCheckRejectsAnExpiredSessionWithoutPersistingTheExpiration() {
        session = activeSession("expired-check", 501L, List.of(1L));
        session.setExpiresAt(java.time.LocalDateTime.now().minusSeconds(1));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);

        assertThatThrownBy(() -> service.check(501L, checkRequest("expired-check", 1, 1L, "A")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_STATE_INVALID:");
                });
        verify(sessionMapper, never()).markExpiredIfActive(any(), any());
    }

    @Test
    void malformedDetailJsonProducesEmptyDetails() {
        BizMockExam exam = new BizMockExam();
        exam.setDetailJson("{bad");

        assertThat(service.toResultVo(exam).getDetails()).isEmpty();
    }

    @Test
    void nonArrayDetailJsonProducesEmptyDetails() {
        BizMockExam exam = new BizMockExam();
        exam.setDetailJson("{\"questionId\":1}");

        assertThat(service.toResultVo(exam).getDetails()).isEmpty();
    }

    @Test
    void legacySnakeCaseDetailIsParsedAsAResultDetail() {
        BizMockExam exam = new BizMockExam();
        exam.setId(9L);
        exam.setSubject(1);
        exam.setScore(0);
        exam.setTotalCount(1);
        exam.setCorrectCount(0);
        exam.setDetailJson("[{\"question_id\":1,\"user_answer\":\"B\",\"right\":false}]");

        var result = service.toResultVo(exam);

        assertThat(result.getDetails()).hasSize(1);
        assertThat(result.getDetails().get(0).getQuestionId()).isEqualTo(1L);
        assertThat(result.getDetails().get(0).getUserAnswer()).isEqualTo("B");
        assertThat(result.getDetails().get(0).getCorrect()).isFalse();
    }

    @Test
    void tamperedQuestionIdsAreRejectedBeforeTheSessionCanBeSubmitted() {
        session = activeSession("token", 501L, List.of(1L, 2L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        MockSubmitRequest submit = submit("token", 1L, "A", 999L, "A");

        assertThatThrownBy(() -> service.submit(501L, submit))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_QUESTION_NOT_IN_SESSION:");
                });
        verify(sessionMapper, never()).markSubmittedIfActive(any(), any(), any());
    }

    @Test
    void replayedSubmissionIsRejectedWhenTheCompareAndSetUpdateLosesTheRace() {
        session = activeSession("token", 501L, List.of(1L, 2L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        when(sessionMapper.markSubmittedIfActive(any(), any(), any())).thenReturn(0);

        assertThatThrownBy(() -> service.submit(501L, submit("token", 1L, "A", 2L, "B")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_STATE_INVALID:");
                });
        verify(mockExamMapper, never()).insert(any(BizMockExam.class));
        verify(wrongBookMapper, never()).upsertWrongBook(any(), any(), any(), any(), any());
    }

    @Test
    void recordsRejectAnUnsupportedSubjectBeforeQueryingExamRecords() {
        SecurityUser student = new SecurityUser(501L, "student", null, Roles.STUDENT, null, true);

        assertThatThrownBy(() -> service.pageRecords(student, 1, 10, 2))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage())
                            .isEqualTo("EXAM_SUBJECT_INVALID: 只支持科目一和科目四");
                });
        verify(mockExamMapper, never()).selectPage(any(), any());
    }

    @Test
    void wrongAnswersArePersistedWithBothTheUserAndCorrectAnswer() {
        MockStartRequest start = new MockStartRequest();
        start.setSubject(1);
        start.setMode("RANDOM");
        start.setQuestionCount(2);
        var started = service.start(501L, start);
        session = capturedSession();
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        when(sessionMapper.markSubmittedIfActive(any(), any(), any())).thenReturn(1);
        when(wrongBookMapper.upsertWrongBook(any(), any(), any(), any(), any())).thenReturn(1);

        service.submit(501L, submit(started.getSessionId(), 1L, "B", 2L, "B"));

        verify(wrongBookMapper).upsertWrongBook(
                org.mockito.ArgumentMatchers.eq(501L),
                org.mockito.ArgumentMatchers.eq(1L),
                org.mockito.ArgumentMatchers.eq("B"),
                org.mockito.ArgumentMatchers.eq("A"),
                any());
    }

    @Test
    void invalidAnswersArePersistedAsNonEmptyBoundedOriginalInput() {
        session = activeSession("invalid-submit", 501L, List.of(1L, 2L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        when(sessionMapper.markSubmittedIfActive(any(), any(), any())).thenReturn(1);
        when(wrongBookMapper.upsertWrongBook(any(), any(), any(), any(), any())).thenReturn(1);
        when(mockExamMapper.insert(any(BizMockExam.class))).thenReturn(1);

        service.submit(501L, submit("invalid-submit", 1L, "  Axyz  ", 2L, "B"));

        ArgumentCaptor<String> userAnswerCaptor = ArgumentCaptor.forClass(String.class);
        verify(wrongBookMapper).upsertWrongBook(
                eq(501L), eq(1L), userAnswerCaptor.capture(), eq("A"), any());
        String lastWrongAnswer = userAnswerCaptor.getValue();
        assertThat(lastWrongAnswer).isNotNull().isNotEmpty().hasSizeLessThanOrEqualTo(32);
        assertThat(lastWrongAnswer).isEqualTo("AXYZ");
    }

    @Test
    void submissionFailsWhenExamRecordCannotBeSaved() {
        session = activeSession("insert-failure", 501L, List.of(1L, 2L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        when(sessionMapper.markSubmittedIfActive(any(), any(), any())).thenReturn(1);
        when(mockExamMapper.insert(any(BizMockExam.class))).thenReturn(0);

        assertThatThrownBy(() -> service.submit(501L,
                submit("insert-failure", 1L, "A", 2L, "B")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_PERSIST_FAILED:");
                });
    }

    @Test
    void submissionMapsExamPersistenceExceptionsToAStableError() {
        session = activeSession("insert-exception", 501L, List.of(1L, 2L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        when(sessionMapper.markSubmittedIfActive(any(), any(), any())).thenReturn(1);
        when(mockExamMapper.insert(any(BizMockExam.class)))
                .thenThrow(new RuntimeException("database unavailable"));

        assertThatThrownBy(() -> service.submit(501L,
                submit("insert-exception", 1L, "A", 2L, "B")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_PERSIST_FAILED:");
                });
    }

    @Test
    void submissionMapsWrongBookPersistenceExceptionsToAStableError() {
        session = activeSession("wrong-book-exception", 501L, List.of(1L, 2L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        when(sessionMapper.markSubmittedIfActive(any(), any(), any())).thenReturn(1);
        when(wrongBookMapper.upsertWrongBook(any(), any(), any(), any(), any()))
                .thenThrow(new RuntimeException("database unavailable"));

        assertThatThrownBy(() -> service.submit(501L,
                submit("wrong-book-exception", 1L, "B", 2L, "B")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_PERSIST_FAILED:");
                });
    }

    @Test
    void submissionPreservesAnExistingBusinessErrorFromWrongBookPersistence() {
        session = activeSession("wrong-book-business-error", 501L, List.of(1L, 2L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        when(sessionMapper.markSubmittedIfActive(any(), any(), any())).thenReturn(1);
        when(wrongBookMapper.upsertWrongBook(any(), any(), any(), any(), any()))
                .thenThrow(new BusinessException(409, "EXAM_WRONG_BOOK_CONFLICT: 错题已锁定"));

        assertThatThrownBy(() -> service.submit(501L,
                submit("wrong-book-business-error", 1L, "B", 2L, "B")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(409);
                    assertThat(error.getMessage()).isEqualTo("EXAM_WRONG_BOOK_CONFLICT: 错题已锁定");
                });
    }

    @Test
    void submissionPreservesAnExistingBusinessErrorFromExamRecordPersistence() {
        session = activeSession("exam-business-error", 501L, List.of(1L, 2L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
        when(sessionMapper.markSubmittedIfActive(any(), any(), any())).thenReturn(1);
        when(mockExamMapper.insert(any(BizMockExam.class)))
                .thenThrow(new BusinessException(409, "EXAM_RECORD_CONFLICT: 考试记录已锁定"));

        assertThatThrownBy(() -> service.submit(501L,
                submit("exam-business-error", 1L, "A", 2L, "B")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(409);
                    assertThat(error.getMessage()).isEqualTo("EXAM_RECORD_CONFLICT: 考试记录已锁定");
                });
    }

    @Test
    void expiredSessionIsRejectedAndMarkedExpired() {
        session = activeSession("expired", 501L, List.of(1L, 2L));
        session.setExpiresAt(java.time.LocalDateTime.now().minusSeconds(1));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);

        assertThatThrownBy(() -> service.submit(501L, submit("expired", 1L, "A", 2L, "B")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage()).startsWith("EXAM_STATE_INVALID:");
                });
        verify(sessionMapper).markExpiredIfActive(any(), any());
    }

    @Test
    void aSessionCannotBeSubmittedByAnotherUser() {
        session = activeSession("owned-by-502", 502L, List.of(1L, 2L));
        when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);

        assertThatThrownBy(() -> service.submit(501L, submit("owned-by-502", 1L, "A", 2L, "B")))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(403);
                    assertThat(error.getMessage()).startsWith("EXAM_FORBIDDEN:");
                });
        verify(sessionMapper, never()).markSubmittedIfActive(any(), any(), any());
    }

    private BizQuestion question(Long id, String answer) {
        return question(id, answer, 1);
    }

    private BizQuestion question(Long id, String answer, int subject) {
        BizQuestion question = new BizQuestion();
        question.setId(id);
        question.setSubject(subject);
        question.setQType(1);
        question.setTitle("题目" + id);
        question.setAnswer(answer);
        question.setAnalysis("设置的解析");
        question.setChapter("交通标志");
        return question;
    }

    private BizMockExamSession capturedSession() {
        org.mockito.ArgumentCaptor<BizMockExamSession> captor =
                org.mockito.ArgumentCaptor.forClass(BizMockExamSession.class);
        verify(sessionMapper).insert(captor.capture());
        return captor.getValue();
    }

    private BizMockExamSession activeSession(String token, Long userId, List<Long> ids) {
        return activeSession(token, userId, 1, ids);
    }

    private BizMockExamSession activeSession(String token, Long userId, int subject, List<Long> ids) {
        BizMockExamSession result = new BizMockExamSession();
        result.setId(1L);
        result.setSessionToken(MockExamService.hashSessionToken(token));
        result.setUserId(userId);
        result.setSubject(subject);
        result.setMode("RANDOM");
        result.setStatus("ACTIVE");
        result.setQuestionIdsJson(ids.toString().replace(" ", ""));
        result.setStartedAt(java.time.LocalDateTime.now().minusMinutes(1));
        result.setExpiresAt(java.time.LocalDateTime.now().plusMinutes(30));
        return result;
    }

    private MockAnswerCheckRequest checkRequest(String sessionId, Integer subject, Long questionId,
                                                String userAnswer) {
        MockAnswerCheckRequest request = new MockAnswerCheckRequest();
        request.setSessionId(sessionId);
        request.setSubject(subject);
        request.setQuestionId(questionId);
        request.setUserAnswer(userAnswer);
        return request;
    }

    private MockSubmitRequest submit(String sessionId, Long firstId, String firstAnswer, Long secondId, String secondAnswer) {
        return submit(1, sessionId, firstId, firstAnswer, secondId, secondAnswer);
    }

    private MockSubmitRequest submit(int subject, String sessionId, Long firstId, String firstAnswer,
                                     Long secondId, String secondAnswer) {
        MockSubmitRequest request = new MockSubmitRequest();
        request.setSessionId(sessionId);
        request.setSubject(subject);
        MockSubmitRequest.AnswerItem first = new MockSubmitRequest.AnswerItem();
        first.setQuestionId(firstId);
        first.setUserAnswer(firstAnswer);
        MockSubmitRequest.AnswerItem second = new MockSubmitRequest.AnswerItem();
        second.setQuestionId(secondId);
        second.setUserAnswer(secondAnswer);
        request.setAnswers(List.of(first, second));
        return request;
    }

    private MockProgressRequest.AnswerItem progressAnswer(Long questionId, String userAnswer) {
        MockProgressRequest.AnswerItem answer = new MockProgressRequest.AnswerItem();
        answer.setQuestionId(questionId);
        answer.setUserAnswer(userAnswer);
        return answer;
    }

    private void assertInvalidSubject(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action)
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(400);
                    assertThat(error.getMessage())
                            .startsWith("EXAM_SUBJECT_INVALID: 只支持科目一和科目四");
                });
    }
}
