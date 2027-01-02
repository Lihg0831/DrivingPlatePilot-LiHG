package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.dto.MockAnswerCheckRequest;
import com.jiakao.ydt.dto.MockAnswerCheckVO;
import com.jiakao.ydt.dto.MockExamDetailVO;
import com.jiakao.ydt.dto.MockExamResultVO;
import com.jiakao.ydt.dto.MockProgressRequest;
import com.jiakao.ydt.dto.MockProgressVO;
import com.jiakao.ydt.dto.MockQuestionActionRequest;
import com.jiakao.ydt.dto.MockQuestionActionVO;
import com.jiakao.ydt.dto.MockStartRequest;
import com.jiakao.ydt.dto.MockStartResponse;
import com.jiakao.ydt.dto.MockSubmitRequest;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.examai.service.SmartDrillAssembler;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizMockExamSessionMapper;
import com.jiakao.ydt.mapper.BizQuestionActionMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * 模拟考试统一协调门面。
 *
 * <p>保留全部既有公共常量、记录类型、遗留构造器与公共方法签名，内部委派至
 * {@link MockExamSessionService}、{@link MockExamScoringService} 与 {@link MockExamHistoryHydrator}。</p>
 */
@Service
public class MockExamService {

    public static final String TUTOR_FORBIDDEN_SIMULATION_CODE = "EXAM_TUTOR_FORBIDDEN_DURING_SIMULATION";

    private final MockExamSessionService sessionService;
    private final MockExamScoringService scoringService;
    private final MockExamHistoryHydrator historyHydrator;

    @Autowired
    public MockExamService(
            MockExamSessionService sessionService,
            MockExamScoringService scoringService,
            MockExamHistoryHydrator historyHydrator) {
        this.sessionService = Objects.requireNonNull(sessionService, "sessionService");
        this.scoringService = Objects.requireNonNull(scoringService, "scoringService");
        this.historyHydrator = Objects.requireNonNull(historyHydrator, "historyHydrator");
    }

    public MockExamService(QuestionQueryService questionQueryService, BizMockExamMapper mockExamMapper,
                           BizWrongBookMapper wrongBookMapper, SysCoachMapper coachMapper,
                           SysStudentMapper studentMapper, BizMockExamSessionMapper sessionMapper,
                           ObjectMapper objectMapper) {
        this(questionQueryService, mockExamMapper, wrongBookMapper, coachMapper, studentMapper,
                sessionMapper, objectMapper, null, null, (SmartDrillAssembler) null, Clock.systemDefaultZone());
    }

    public MockExamService(QuestionQueryService questionQueryService, BizMockExamMapper mockExamMapper,
                           BizWrongBookMapper wrongBookMapper, SysCoachMapper coachMapper,
                           SysStudentMapper studentMapper, BizMockExamSessionMapper sessionMapper,
                           ObjectMapper objectMapper, BizQuestionActionMapper actionMapper) {
        this(questionQueryService, mockExamMapper, wrongBookMapper, coachMapper, studentMapper,
                sessionMapper, objectMapper, actionMapper, null, (SmartDrillAssembler) null, Clock.systemDefaultZone());
    }

    public MockExamService(QuestionQueryService questionQueryService, BizMockExamMapper mockExamMapper,
                           BizWrongBookMapper wrongBookMapper, SysCoachMapper coachMapper,
                           SysStudentMapper studentMapper, BizMockExamSessionMapper sessionMapper,
                           ObjectMapper objectMapper, BizQuestionActionMapper actionMapper,
                           ApplicationEventPublisher eventPublisher) {
        this(questionQueryService, mockExamMapper, wrongBookMapper, coachMapper, studentMapper,
                sessionMapper, objectMapper, actionMapper, eventPublisher,
                (SmartDrillAssembler) null, Clock.systemDefaultZone());
    }

    public MockExamService(QuestionQueryService questionQueryService, BizMockExamMapper mockExamMapper,
                           BizWrongBookMapper wrongBookMapper, SysCoachMapper coachMapper,
                           SysStudentMapper studentMapper, BizMockExamSessionMapper sessionMapper,
                           ObjectMapper objectMapper, BizQuestionActionMapper actionMapper,
                           ApplicationEventPublisher eventPublisher,
                           ObjectProvider<SmartDrillAssembler> smartDrillAssemblerProvider) {
        this(questionQueryService, mockExamMapper, wrongBookMapper, coachMapper, studentMapper,
                sessionMapper, objectMapper, actionMapper, eventPublisher,
                smartDrillAssemblerProvider == null ? null : smartDrillAssemblerProvider.getIfAvailable(),
                Clock.systemDefaultZone());
    }

    public MockExamService(QuestionQueryService questionQueryService, BizMockExamMapper mockExamMapper,
                           BizWrongBookMapper wrongBookMapper, SysCoachMapper coachMapper,
                           SysStudentMapper studentMapper, BizMockExamSessionMapper sessionMapper,
                           ObjectMapper objectMapper, BizQuestionActionMapper actionMapper,
                           ApplicationEventPublisher eventPublisher,
                           SmartDrillAssembler smartDrillAssembler,
                           Clock clock) {
        Clock effectiveClock = clock == null ? Clock.systemDefaultZone() : clock;
        this.historyHydrator = new MockExamHistoryHydrator(
                questionQueryService, mockExamMapper, coachMapper, studentMapper, objectMapper, effectiveClock);
        this.sessionService = new MockExamSessionService(
                questionQueryService, wrongBookMapper, sessionMapper, objectMapper, actionMapper,
                smartDrillAssembler, this.historyHydrator, effectiveClock);
        this.scoringService = new MockExamScoringService(
                questionQueryService, mockExamMapper, wrongBookMapper, objectMapper, eventPublisher,
                this.sessionService, this.historyHydrator, effectiveClock);
    }

    @Transactional(rollbackFor = Exception.class)
    public MockStartResponse start(Long userId, MockStartRequest req) {
        return sessionService.start(userId, req);
    }

    @Transactional(rollbackFor = Exception.class)
    public MockQuestionActionVO updateAction(Long userId, MockQuestionActionRequest req) {
        return sessionService.updateAction(userId, req);
    }

    @Transactional(rollbackFor = Exception.class)
    public MockProgressVO progress(Long userId, MockProgressRequest req) {
        return scoringService.progress(userId, req);
    }

    @Transactional(readOnly = true)
    public MockAnswerCheckVO check(Long userId, MockAnswerCheckRequest req) {
        return scoringService.check(userId, req);
    }

    @Transactional(rollbackFor = Exception.class)
    public MockExamResultVO submitGuest(MockSubmitRequest req) {
        return scoringService.submitGuest(req);
    }

    @Transactional(rollbackFor = Exception.class)
    public BizMockExam submit(Long userId, MockSubmitRequest req) {
        return scoringService.submit(userId, req);
    }

    public MockExamResultVO toResultVo(BizMockExam exam) {
        return historyHydrator.toResultVo(exam);
    }

    public Page<BizMockExam> pageRecords(SecurityUser u, long current, long size, Integer subject) {
        return historyHydrator.pageRecords(u, current, size, subject);
    }

    @Transactional(readOnly = true)
    public void validateTutorAccess(
            SecurityUser user,
            boolean publicEndpoint,
            String sourceContext,
            String sessionId,
            Long examId,
            Long questionId) {
        sessionService.validateTutorAccess(user, publicEndpoint, sourceContext, sessionId, examId, questionId);
    }

    @Transactional(readOnly = true)
    public SubmittedGuestSession loadSubmittedGuestSession(String rawSessionId) {
        return sessionService.loadSubmittedGuestSession(rawSessionId);
    }

    @Transactional(readOnly = true)
    public BizMockExam loadOwnedExam(Long userId, Long examId) {
        return historyHydrator.loadOwnedExam(userId, examId);
    }

    public List<MockExamDetailVO> parseExamDetails(String detailJson) {
        return historyHydrator.parseExamDetails(detailJson);
    }

    public void hydrateRecordDetails(List<BizMockExam> records) {
        historyHydrator.hydrateRecordDetails(records);
    }

    static String hashSessionToken(String token) {
        return MockExamSessionService.hashSessionToken(token);
    }

    public record SubmittedGuestSession(
            Integer subject,
            String mode,
            List<Long> questionIds,
            LocalDateTime submittedAt
    ) {
    }
}
