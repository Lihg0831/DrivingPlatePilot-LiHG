package com.jiakao.ydt.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.MockStartRequest;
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

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MockExamSessionServiceTest {

    private QuestionQueryService questionQueryService;
    private BizMockExamSessionMapper sessionMapper;
    private MockExamHistoryHydrator historyHydrator;
    private MockExamSessionService sessionService;

    @BeforeEach
    void setUp() {
        questionQueryService = mock(QuestionQueryService.class);
        sessionMapper = mock(BizMockExamSessionMapper.class);
        ObjectMapper objectMapper = new ObjectMapper();
        Clock clock = Clock.fixed(Instant.parse("2027-01-02T05:00:00Z"), ZoneOffset.UTC);
        historyHydrator = new MockExamHistoryHydrator(
                questionQueryService, mock(BizMockExamMapper.class),
                mock(SysCoachMapper.class), mock(SysStudentMapper.class), objectMapper, clock);
        sessionService = new MockExamSessionService(
                questionQueryService, mock(BizWrongBookMapper.class), sessionMapper,
                objectMapper, mock(BizQuestionActionMapper.class), null, historyHydrator, clock);
    }

    @Test
    void startsGuestSessionClaimsAndLoadsSubmittedGuestSession() {
        BizQuestion q = new BizQuestion();
        q.setId(11L);
        q.setSubject(1);
        q.setTitle("路口减速让行");
        q.setAnswer("A");
        when(questionQueryService.listBySubject(1)).thenReturn(List.of(q));

        MockStartRequest req = new MockStartRequest();
        req.setSubject(1);
        req.setMode("RANDOM");
        req.setQuestionCount(1);

        var started = sessionService.start(null, req);
        assertThat(started.getSessionId()).isNotBlank();
        assertThat(started.getQuestions()).extracting("id").containsExactly(11L);

        BizMockExamSession active = sessionService.requireSession(null, started.getSessionId(), 1);
        assertThat(active.getStatus()).isEqualTo("ACTIVE");

        assertThatThrownBy(() -> sessionService.loadSubmittedGuestSession(started.getSessionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("EXAM_STATE_INVALID");

        sessionService.claimSession(active);
        var submitted = sessionService.loadSubmittedGuestSession(started.getSessionId());
        assertThat(submitted.subject()).isEqualTo(1);
        assertThat(submitted.questionIds()).containsExactly(11L);
    }

    @Test
    void validateTutorAccessBlocksActiveSimulationContainingQuestion() {
        BizMockExamSession sim = new BizMockExamSession();
        sim.setId(10L);
        sim.setUserId(501L);
        sim.setMode("SIMULATION");
        sim.setStatus("ACTIVE");
        sim.setQuestionIdsJson("[11,12]");
        sim.setExpiresAt(LocalDateTime.of(2027, 1, 2, 6, 0));
        when(sessionMapper.selectList(any())).thenReturn(List.of(sim));

        var user = new com.jiakao.ydt.security.SecurityUser(501L, "stu", "", "STUDENT", 1L, true);
        assertThatThrownBy(() -> sessionService.validateTutorAccess(
                user, false, "WRONG_BOOK", null, null, 11L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining(MockExamService.TUTOR_FORBIDDEN_SIMULATION_CODE);
    }
}
