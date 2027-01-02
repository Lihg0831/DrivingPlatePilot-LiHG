package com.jiakao.ydt.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.alert.event.MockExamSubmittedEvent;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.MockAnswerCheckRequest;
import com.jiakao.ydt.dto.MockProgressRequest;
import com.jiakao.ydt.dto.MockSubmitRequest;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizMockExamSession;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizMockExamSessionMapper;
import com.jiakao.ydt.mapper.BizQuestionActionMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MockExamScoringServiceTest {

    private QuestionQueryService questionQueryService;
    private BizMockExamMapper mockExamMapper;
    private BizWrongBookMapper wrongBookMapper;
    private BizMockExamSessionMapper sessionMapper;
    private ApplicationEventPublisher eventPublisher;
    private MockExamScoringService scoringService;

    @BeforeEach
    void setUp() {
        questionQueryService = mock(QuestionQueryService.class);
        mockExamMapper = mock(BizMockExamMapper.class);
        wrongBookMapper = mock(BizWrongBookMapper.class);
        sessionMapper = mock(BizMockExamSessionMapper.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        ObjectMapper objectMapper = new ObjectMapper();
        Clock clock = Clock.fixed(Instant.parse("2027-01-02T05:00:00Z"), ZoneOffset.UTC);

        MockExamHistoryHydrator hydrator = new MockExamHistoryHydrator(
                questionQueryService, mockExamMapper,
                mock(SysCoachMapper.class), mock(SysStudentMapper.class), objectMapper, clock);
        MockExamSessionService sessionService = new MockExamSessionService(
                questionQueryService, wrongBookMapper, sessionMapper,
                objectMapper, mock(BizQuestionActionMapper.class), null, hydrator, clock);
        scoringService = new MockExamScoringService(
                questionQueryService, mockExamMapper, wrongBookMapper,
                objectMapper, eventPublisher, sessionService, hydrator, clock);
    }

    @Test
    void gradesSubmissionUpsertsWrongBookAndPublishesSubmittedEvent() {
        BizMockExamSession session = new BizMockExamSession();
        session.setId(5L);
        session.setSessionToken(MockExamSessionService.hashSessionToken("tok-1"));
        session.setUserId(501L);
        session.setSubject(1);
        session.setMode("RANDOM");
        session.setStatus("ACTIVE");
        session.setQuestionIdsJson("[1,2]");
        session.setExpiresAt(LocalDateTime.of(2027, 1, 2, 6, 0));
        when(sessionMapper.selectOne(any())).thenReturn(session);
        when(sessionMapper.markSubmittedIfActive(any(), any(), any())).thenReturn(1);
        when(wrongBookMapper.upsertWrongBook(any(), any(), any(), any(), any())).thenReturn(1);
        when(mockExamMapper.insert(any(BizMockExam.class))).thenReturn(1);

        BizQuestion q1 = q(1L, "A");
        BizQuestion q2 = q(2L, "BC");
        when(questionQueryService.mapByIds(any())).thenReturn(Map.of(1L, q1, 2L, q2));

        MockProgressRequest progress = new MockProgressRequest();
        progress.setSessionId("tok-1");
        progress.setSubject(1);
        MockProgressRequest.AnswerItem p1 = new MockProgressRequest.AnswerItem();
        p1.setQuestionId(1L);
        p1.setUserAnswer("B");
        progress.setAnswers(List.of(p1));
        assertThat(scoringService.progress(501L, progress).getWrongCount()).isEqualTo(1);

        MockAnswerCheckRequest check = new MockAnswerCheckRequest();
        check.setSessionId("tok-1");
        check.setSubject(1);
        check.setQuestionId(2L);
        check.setUserAnswer("CB");
        assertThat(scoringService.check(501L, check).isCorrect()).isTrue();

        MockSubmitRequest submit = new MockSubmitRequest();
        submit.setSessionId("tok-1");
        submit.setSubject(1);
        submit.setDurationSec(30);
        MockSubmitRequest.AnswerItem a1 = new MockSubmitRequest.AnswerItem();
        a1.setQuestionId(1L);
        a1.setUserAnswer("B");
        MockSubmitRequest.AnswerItem a2 = new MockSubmitRequest.AnswerItem();
        a2.setQuestionId(2L);
        a2.setUserAnswer("CB");
        submit.setAnswers(List.of(a1, a2));

        BizMockExam saved = scoringService.submit(501L, submit);
        assertThat(saved.getScore()).isEqualTo(50);
        assertThat(saved.getCorrectCount()).isEqualTo(1);
        verify(wrongBookMapper).upsertWrongBook(any(), any(), any(), any(), any());
        verify(eventPublisher).publishEvent(any(MockExamSubmittedEvent.class));
    }

    @Test
    void rejectsCheckOnSimulationSessions() {
        BizMockExamSession session = new BizMockExamSession();
        session.setId(6L);
        session.setSessionToken(MockExamSessionService.hashSessionToken("sim-1"));
        session.setUserId(501L);
        session.setSubject(1);
        session.setMode("SIMULATION");
        session.setStatus("ACTIVE");
        session.setQuestionIdsJson("[1]");
        session.setExpiresAt(LocalDateTime.of(2027, 1, 2, 6, 0));
        when(sessionMapper.selectOne(any())).thenReturn(session);

        MockAnswerCheckRequest check = new MockAnswerCheckRequest();
        check.setSessionId("sim-1");
        check.setSubject(1);
        check.setQuestionId(1L);
        check.setUserAnswer("A");

        assertThatThrownBy(() -> scoringService.check(501L, check))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("EXAM_MODE_INVALID");
    }

    private static BizQuestion q(Long id, String answer) {
        BizQuestion q = new BizQuestion();
        q.setId(id);
        q.setSubject(1);
        q.setTitle("题目" + id);
        q.setAnswer(answer);
        q.setAnalysis("解析");
        q.setChapter("交规");
        return q;
    }
}
