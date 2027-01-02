package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.alert.event.MockExamSubmittedEvent;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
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
import com.jiakao.ydt.dto.QuestionExamVO;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizMockExamSession;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizWrongBook;
import com.jiakao.ydt.entity.BizQuestionAction;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.examai.dto.SmartDrillPlanVO;
import com.jiakao.ydt.examai.service.SmartDrillAssembler;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizMockExamSessionMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.BizQuestionActionMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class MockExamService {

    public static final String TUTOR_FORBIDDEN_SIMULATION_CODE = "EXAM_TUTOR_FORBIDDEN_DURING_SIMULATION";

    private static final int PASS_SCORE = 90;
    private static final long SESSION_TTL_MINUTES = 45;
    private static final String SESSION_ACTIVE = "ACTIVE";
    private static final String MODE_SMART_DRILL = "SMART_DRILL";
    private static final String INVALID_SUBJECT_MESSAGE =
            "EXAM_SUBJECT_INVALID: 只支持科目一和科目四";
    private static final String WRONG_BOOK_EMPTY_MESSAGE =
            "EXAM_WRONG_BOOK_EMPTY: 当前科目暂无可用错题";
    private static final String QUESTION_COUNT_INVALID_MESSAGE =
            "EXAM_QUESTION_COUNT_INVALID: 题库题目数量不足，无法开始模拟考试";
    private static final String MODE_INVALID_PREFIX = "EXAM_MODE_INVALID: ";
    private static final String FORBIDDEN_PREFIX = "EXAM_FORBIDDEN: ";
    private static final String SESSION_NOT_FOUND_PREFIX = "EXAM_SESSION_NOT_FOUND: ";
    private static final String SUBJECT_MISMATCH_PREFIX = "EXAM_SUBJECT_MISMATCH: ";
    private static final String STATE_INVALID_PREFIX = "EXAM_STATE_INVALID: ";
    private static final String QUESTION_NOT_IN_SESSION_PREFIX = "EXAM_QUESTION_NOT_IN_SESSION: ";
    private static final String QUESTION_NOT_FOUND_PREFIX = "EXAM_QUESTION_NOT_FOUND: ";
    private static final String SESSION_INVALID_PREFIX = "EXAM_SESSION_INVALID: ";
    private static final String ANSWER_INVALID_PREFIX = "EXAM_ANSWER_INVALID: ";
    private static final String ACTION_SAVE_FAILED_PREFIX = "EXAM_ACTION_SAVE_FAILED: ";
    private static final String PERSIST_FAILED_PREFIX = "EXAM_PERSIST_FAILED: ";
    private static final String SESSION_EXPIRED = "EXPIRED";
    private static final String SESSION_SUBMITTED = "SUBMITTED";
    private static final int MAX_GUEST_SESSION_COUNT = 4096;
    private static final long GUEST_SESSION_RETENTION_MINUTES = 5;
    private static final long GUEST_SUBMITTED_RETENTION_MINUTES = 30;
    private static final SecureRandom SESSION_RANDOM = new SecureRandom();

    private final QuestionQueryService questionQueryService;
    private final BizMockExamMapper mockExamMapper;
    private final BizWrongBookMapper wrongBookMapper;
    private final SysCoachMapper coachMapper;
    private final SysStudentMapper studentMapper;
    private final BizMockExamSessionMapper sessionMapper;
    private final ObjectMapper objectMapper;
    private final BizQuestionActionMapper actionMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final SmartDrillAssembler smartDrillAssembler;
    private final Clock clock;
    private final GuestSessionStore guestSessionStore = new GuestSessionStore();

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

    @Autowired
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
        this.questionQueryService = questionQueryService;
        this.mockExamMapper = mockExamMapper;
        this.wrongBookMapper = wrongBookMapper;
        this.coachMapper = coachMapper;
        this.studentMapper = studentMapper;
        this.sessionMapper = sessionMapper;
        this.objectMapper = objectMapper;
        this.actionMapper = actionMapper;
        this.eventPublisher = eventPublisher;
        this.smartDrillAssembler = smartDrillAssembler;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
    }

    /**
     * Creates a server-owned question snapshot. Only the opaque token is sent
     * to the browser; the database stores its SHA-256 digest.
     */
    @Transactional(rollbackFor = Exception.class)
    public MockStartResponse start(Long userId, MockStartRequest req) {
        validateStartRequest(req);
        String mode = normalizeMode(req.getMode());
        String normLicense = QuestionQueryService.normalizeLicenseTypeFilter(req.getLicenseType());
        String normRegion = QuestionQueryService.normalizeRegionCodeFilter(req.getRegionCode());
        String normTopic = QuestionQueryService.normalizeSpecialTopicFilter(req.getSpecialTopic());
        if (req.isWrongBook() && "SIMULATION".equals(mode)) {
            throw new BusinessException(400, MODE_INVALID_PREFIX + "错题本练习不支持实战模拟");
        }
        if (req.isWrongBook() && MODE_SMART_DRILL.equals(mode)) {
            throw new BusinessException(400, MODE_INVALID_PREFIX + "AI 靶向特训与错题本练习不能同时开启");
        }
        if (userId == null && MODE_SMART_DRILL.equals(mode)
                && (req.getSeedQuestionIds() == null || req.getSeedQuestionIds().isEmpty())) {
            throw new BusinessException(400, FORBIDDEN_PREFIX + "游客模式仅支持基于本场错题的变体巩固");
        }
        List<BizQuestion> list = questionsForStart(userId, req, mode, normLicense, normRegion, normTopic);
        if (list.isEmpty()) {
            if (req.isWrongBook()) {
                throw new BusinessException(400, WRONG_BOOK_EMPTY_MESSAGE);
            }
            String subjectLabel = Integer.valueOf(1).equals(req.getSubject()) ? "科目一" : "科目四";
            throw new BusinessException(400,
                    "EXAM_QUESTION_POOL_EMPTY: " + subjectLabel + "题库暂无可用题目");
        }

        List<QuestionExamVO> examVos;
        SmartDrillPlanVO drillPlan = null;
        if (MODE_SMART_DRILL.equals(mode)) {
            if (smartDrillAssembler != null) {
                boolean allowVector = userId != null;
                SmartDrillAssembler.SmartDrillSelection selection =
                        smartDrillAssembler.assemble(userId, req, list, allowVector);
                examVos = selection.items();
                drillPlan = selection.plan();
            } else {
                int smartLimit = Math.min(SmartDrillAssembler.MAX_SMART_DRILL_COUNT,
                        req.getQuestionCount() == null ? SmartDrillAssembler.DEFAULT_SMART_DRILL_COUNT : req.getQuestionCount());
                Collections.shuffle(list);
                examVos = list.stream().limit(Math.min(smartLimit, list.size())).map(this::toExamVo).toList();
            }
        } else {
            int n;
            if ("SIMULATION".equals(mode)) {
                n = requiredSimulationCount(req.getSubject());
                if (list.size() < n) {
                    throw new BusinessException(400, QUESTION_COUNT_INVALID_MESSAGE);
                }
                Collections.shuffle(list);
            } else if ("SEQUENTIAL".equals(mode)) {
                int startNo = req.getStartQuestionNo() == null ? 1 : req.getStartQuestionNo();
                if (startNo > list.size()) {
                    throw new BusinessException(400, QUESTION_COUNT_INVALID_MESSAGE);
                }
                list = new ArrayList<>(list.subList(startNo - 1, list.size()));
                n = Math.min(requestedQuestionCount(req), list.size());
            } else {
                Collections.shuffle(list);
                n = Math.min(requestedQuestionCount(req), list.size());
            }
            List<BizQuestion> selected = list.stream().limit(n).toList();
            examVos = selected.stream().map(this::toExamVo).collect(Collectors.toList());
        }

        if (examVos.isEmpty()) {
            throw new BusinessException(400, QUESTION_COUNT_INVALID_MESSAGE);
        }
        List<Long> questionIds = examVos.stream().map(QuestionExamVO::getId).toList();
        if (questionIds.stream().anyMatch(Objects::isNull)) {
            throw new BusinessException(400, SESSION_INVALID_PREFIX + "题库存在无效题目编号");
        }
        LocalDateTime startedAt = LocalDateTime.now(clock);
        LocalDateTime expiresAt = startedAt.plusMinutes(SESSION_TTL_MINUTES);
        String rawToken = newSessionToken();

        BizMockExamSession session = new BizMockExamSession();
        session.setSessionToken(hashSessionToken(rawToken));
        session.setUserId(userId);
        session.setSubject(req.getSubject());
        session.setMode(mode);
        session.setQuestionIdsJson(writeQuestionIds(questionIds));
        session.setStartedAt(startedAt);
        session.setExpiresAt(expiresAt);
        session.setStatus(SESSION_ACTIVE);
        if (userId == null) {
            guestSessionStore.put(session, startedAt);
        } else {
            int inserted;
            try {
                inserted = sessionMapper.insert(session);
            } catch (BusinessException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new BusinessException(400, PERSIST_FAILED_PREFIX + "考试会话创建失败");
            }
            if (inserted != 1 || session.getId() == null) {
                throw new BusinessException(400, PERSIST_FAILED_PREFIX + "考试会话创建失败");
            }
        }

        Map<Long, MockQuestionActionVO> actions = Map.of();
        if (userId != null && actionMapper != null) {
            List<BizQuestionAction> saved;
            try {
                saved = actionMapper.selectByUserAndQuestionIds(userId, questionIds);
            } catch (BusinessException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new BusinessException(400, PERSIST_FAILED_PREFIX + "题目动作读取失败");
            }
            actions = saved == null ? Map.of() : saved.stream().collect(Collectors.toMap(
                    BizQuestionAction::getQuestionId,
                    action -> new MockQuestionActionVO(action.getQuestionId(),
                            Boolean.TRUE.equals(action.getFavorite()), Boolean.TRUE.equals(action.getMarked())),
                    (left, right) -> right));
        }
        return new MockStartResponse(rawToken, expiresAt, examVos, actions, drillPlan);
    }

    private List<BizQuestion> questionsForStart(
            Long userId,
            MockStartRequest req,
            String mode,
            String normLicense,
            String normRegion,
            String normTopic) {
        List<BizQuestion> listedQuestions;
        try {
            listedQuestions = questionQueryService.listBySubject(req.getSubject());
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new BusinessException(400, PERSIST_FAILED_PREFIX + "题库查询失败");
        }
        List<BizQuestion> subjectQuestions = listedQuestions == null
                ? new ArrayList<>()
                : listedQuestions.stream()
                .filter(Objects::nonNull)
                .filter(question -> Objects.equals(question.getSubject(), req.getSubject()))
                .collect(Collectors.toCollection(ArrayList::new));
        List<BizQuestion> filtered = new ArrayList<>(QuestionQueryService.filterInMemory(
                subjectQuestions, normLicense, normRegion, normTopic));
        if (!req.isWrongBook()) {
            if ("SIMULATION".equals(mode)
                    && ("A".equals(normLicense) || "B".equals(normLicense)
                    || "D".equals(normLicense) || "E".equals(normLicense) || "F".equals(normLicense))) {
                int required = requiredSimulationCount(req.getSubject());
                if (filtered.size() < required) {
                    Set<Long> selectedIds = filtered.stream()
                            .map(BizQuestion::getId)
                            .filter(Objects::nonNull)
                            .collect(Collectors.toSet());
                    List<BizQuestion> backfillPool = subjectQuestions.stream()
                            .filter(q -> q.getId() != null && !selectedIds.contains(q.getId()))
                            .filter(QuestionQueryService::isGenericC1C2)
                            .filter(q -> QuestionQueryService.matchesRegionCode(q, normRegion))
                            .filter(q -> QuestionQueryService.matchesSpecialTopic(q, normTopic))
                            .collect(Collectors.toCollection(ArrayList::new));
                    Collections.shuffle(backfillPool);
                    int needed = required - filtered.size();
                    for (int i = 0; i < Math.min(needed, backfillPool.size()); i++) {
                        filtered.add(backfillPool.get(i));
                    }
                }
            }
            return filtered;
        }
        if (userId == null) {
            throw new BusinessException(400, FORBIDDEN_PREFIX + "错题本练习需要登录");
        }
        List<BizWrongBook> wrongBooks;
        try {
            wrongBooks = wrongBookMapper.selectList(new LambdaQueryWrapper<BizWrongBook>()
                    .eq(BizWrongBook::getUserId, userId));
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new BusinessException(400, PERSIST_FAILED_PREFIX + "错题本查询失败");
        }
        Set<Long> wrongIds = (wrongBooks == null ? List.<BizWrongBook>of() : wrongBooks).stream()
                .map(BizWrongBook::getQuestionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return filtered.stream()
                .filter(question -> Objects.equals(question.getSubject(), req.getSubject()))
                .filter(question -> question.getId() != null && wrongIds.contains(question.getId()))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    @Transactional(rollbackFor = Exception.class)
    public MockQuestionActionVO updateAction(Long userId, MockQuestionActionRequest req) {
        if (req == null) throw new BusinessException(400, ANSWER_INVALID_PREFIX + "题目动作不能为空");
        requireMockSubject(req.getSubject());
        if (userId == null) throw new BusinessException(400, FORBIDDEN_PREFIX + "用户不能为空");
        BizMockExamSession session = requireSession(userId, req.getSessionId(), req.getSubject());
        if (!parseQuestionIds(session.getQuestionIdsJson()).contains(req.getQuestionId())) {
            throw new BusinessException(400, QUESTION_NOT_IN_SESSION_PREFIX + "题目不属于当前考试");
        }
        if (req.isFavorite() || req.isMarked()) {
            int affected;
            try {
                affected = actionMapper == null ? 0 : actionMapper.upsertState(userId, req.getQuestionId(),
                        req.isFavorite(), req.isMarked(), LocalDateTime.now());
            } catch (BusinessException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new BusinessException(400, ACTION_SAVE_FAILED_PREFIX + "动作保存失败");
            }
            if (affected != 1) {
                throw new BusinessException(400, ACTION_SAVE_FAILED_PREFIX + "动作保存失败");
            }
        } else {
            int affected;
            try {
                affected = actionMapper == null ? -1 : actionMapper.delete(new LambdaQueryWrapper<BizQuestionAction>()
                        .eq(BizQuestionAction::getUserId, userId)
                        .eq(BizQuestionAction::getQuestionId, req.getQuestionId()));
            } catch (BusinessException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new BusinessException(400, ACTION_SAVE_FAILED_PREFIX + "动作保存失败");
            }
            if (affected < 0) {
                throw new BusinessException(400, ACTION_SAVE_FAILED_PREFIX + "动作保存失败");
            }
        }
        return new MockQuestionActionVO(req.getQuestionId(), req.isFavorite(), req.isMarked());
    }

    @Transactional(rollbackFor = Exception.class)
    public MockProgressVO progress(Long userId, MockProgressRequest req) {
        if (req == null) {
            throw new BusinessException(400, ANSWER_INVALID_PREFIX + "答题进度不能为空");
        }
        requireMockSubject(req.getSubject());
        BizMockExamSession session = requireSession(userId, req.getSessionId(), req.getSubject());
        Set<Long> expectedIds = parseQuestionIds(session.getQuestionIdsJson());
        validateAnswerItems(expectedIds, req.getAnswers(), MockProgressRequest.AnswerItem::getQuestionId, false);
        int wrong = countWrong(req.getSubject(), req.getAnswers());
        int maxWrong = maxWrong(req.getSubject());
        MockProgressVO vo = new MockProgressVO();
        vo.setWrongCount(wrong);
        vo.setMaxWrong(maxWrong);
        vo.setFailed(wrong > maxWrong);
        return vo;
    }

    @Transactional(readOnly = true)
    public MockAnswerCheckVO check(Long userId, MockAnswerCheckRequest req) {
        if (req == null) {
            throw new BusinessException(400, ANSWER_INVALID_PREFIX + "答案检查请求不能为空");
        }
        requireMockSubject(req.getSubject());
        BizMockExamSession session = requireSession(userId, req.getSessionId(), req.getSubject(), false);
        String mode = session.getMode() == null
                ? ""
                : session.getMode().trim().toUpperCase(Locale.ROOT);
        if ("SIMULATION".equals(mode)) {
            throw new BusinessException(400, MODE_INVALID_PREFIX + "实战模拟考试不支持逐题答案检查");
        }
        if (!"RANDOM".equals(mode) && !"SEQUENTIAL".equals(mode) && !MODE_SMART_DRILL.equals(mode)) {
            throw new BusinessException(400, MODE_INVALID_PREFIX + "当前考试模式不支持逐题答案检查");
        }

        Set<Long> expectedIds = parseQuestionIds(session.getQuestionIdsJson());
        if (req.getQuestionId() == null || !expectedIds.contains(req.getQuestionId())) {
            throw new BusinessException(400, QUESTION_NOT_IN_SESSION_PREFIX + "题目不属于当前考试");
        }
        Map<Long, BizQuestion> questionMap = fetchQuestionMap(req.getSubject(),
                List.of(req.getQuestionId()));
        BizQuestion question = QuestionQueryService.questionById(questionMap, req.getQuestionId());
        if (question == null) {
            throw new BusinessException(400, QUESTION_NOT_FOUND_PREFIX + "题目不存在: " + req.getQuestionId());
        }
        boolean correct = isCorrectAnswer(req.getUserAnswer(), question.getAnswer());
        return new MockAnswerCheckVO(
                question.getId(),
                req.getUserAnswer(),
                correct,
                question.getAnswer(),
                question.getAnalysis(),
                question.getChapter());
    }

    private Integer requireMockSubject(Integer subject) {
        if (!Integer.valueOf(1).equals(subject) && !Integer.valueOf(4).equals(subject)) {
            throw new BusinessException(400, INVALID_SUBJECT_MESSAGE);
        }
        return subject;
    }

    private int requiredSimulationCount(Integer subject) {
        Integer mockSubject = requireMockSubject(subject);
        if (Integer.valueOf(1).equals(mockSubject)) {
            return 100;
        }
        if (Integer.valueOf(4).equals(mockSubject)) {
            return 50;
        }
        throw new BusinessException(400, INVALID_SUBJECT_MESSAGE);
    }

    private void validateStartRequest(MockStartRequest req) {
        requireMockSubject(req == null ? null : req.getSubject());
        if (requestedQuestionCount(req) < 1) {
            throw new BusinessException(400, QUESTION_COUNT_INVALID_MESSAGE);
        }
        if (req.getStartQuestionNo() != null && req.getStartQuestionNo() < 1) {
            throw new BusinessException(400, QUESTION_COUNT_INVALID_MESSAGE);
        }
        if (req.getChapter() != null && req.getChapter().codePointCount(0, req.getChapter().length()) > 64) {
            throw new BusinessException(400, MODE_INVALID_PREFIX + "章节名称不能超过 64 个字符");
        }
        if (req.getSeedQuestionIds() != null && req.getSeedQuestionIds().size() > SmartDrillAssembler.MAX_SEED_QUESTIONS) {
            throw new BusinessException(400, MODE_INVALID_PREFIX + "种子题目最多支持 " + SmartDrillAssembler.MAX_SEED_QUESTIONS + " 道");
        }
    }

    private int requestedQuestionCount(MockStartRequest req) {
        return req == null || req.getQuestionCount() == null ? 20 : req.getQuestionCount();
    }

    private String normalizeMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return "RANDOM";
        }
        String mode = raw.trim().toUpperCase(Locale.ROOT);
        if ("RANDOM".equals(mode) || "SEQUENTIAL".equals(mode)
                || "SIMULATION".equals(mode) || MODE_SMART_DRILL.equals(mode)) {
            return mode;
        }
        throw new BusinessException(400, MODE_INVALID_PREFIX + "不支持的考试模式: " + raw);
    }

    private QuestionExamVO toExamVo(BizQuestion q) {
        QuestionExamVO vo = new QuestionExamVO();
        BeanUtils.copyProperties(q, vo);
        return vo;
    }

    @Transactional(rollbackFor = Exception.class)
    public MockExamResultVO submitGuest(MockSubmitRequest req) {
        Submission submission = prepareSubmission(null, req);
        claimSession(submission.session());
        return toResultVo(submission.graded(), null);
    }

    @Transactional(rollbackFor = Exception.class)
    public BizMockExam submit(Long userId, MockSubmitRequest req) {
        Submission submission = prepareSubmission(userId, req);
        claimSession(submission.session());
        LocalDateTime now = LocalDateTime.now(clock);
        for (WrongAnswer wrong : submission.graded().wrongAnswers()) {
            upsertWrong(userId, wrong, now);
        }
        BizMockExam exam = new BizMockExam();
        exam.setUserId(userId);
        exam.setSubject(req.getSubject());
        exam.setScore(submission.graded().score());
        exam.setTotalCount(submission.graded().total());
        exam.setCorrectCount(submission.graded().correct());
        exam.setDurationSec(req.getDurationSec());
        exam.setDetailJson(submission.graded().detailJson());
        int inserted;
        try {
            inserted = mockExamMapper.insert(exam);
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new BusinessException(400, PERSIST_FAILED_PREFIX + "考试记录保存失败");
        }
        if (inserted != 1) {
            throw new BusinessException(400, PERSIST_FAILED_PREFIX + "考试记录保存失败");
        }
        if (eventPublisher != null && userId != null) {
            eventPublisher.publishEvent(new MockExamSubmittedEvent(
                    userId, req.getSubject(), exam.getScore(), now));
        }
        return exam;
    }

    private Submission prepareSubmission(Long userId, MockSubmitRequest req) {
        if (req == null) {
            throw new BusinessException(400, ANSWER_INVALID_PREFIX + "答题内容不能为空");
        }
        requireMockSubject(req.getSubject());
        if (req.getAnswers() == null) {
            throw new BusinessException(400, ANSWER_INVALID_PREFIX + "答题内容不能为空");
        }
        BizMockExamSession session = requireSession(userId, req.getSessionId(), req.getSubject());
        Set<Long> expectedIds = parseQuestionIds(session.getQuestionIdsJson());
        validateAnswerItems(expectedIds, req.getAnswers(), MockSubmitRequest.AnswerItem::getQuestionId, true);
        return new Submission(session, grade(req));
    }

    private void claimSession(BizMockExamSession session) {
        LocalDateTime now = LocalDateTime.now(clock);
        if (session.getUserId() == null) {
            guestSessionStore.claim(session.getSessionToken(), now);
            return;
        }
        int updated;
        try {
            updated = sessionMapper.markSubmittedIfActive(session.getId(), now, now);
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new BusinessException(400, PERSIST_FAILED_PREFIX + "考试会话提交状态更新失败");
        }
        if (updated != 1) {
            throw new BusinessException(400, STATE_INVALID_PREFIX + "考试会话已提交或已过期，不能重复交卷");
        }
    }

    private BizMockExamSession requireSession(Long userId, String rawToken, Integer subject) {
        return requireSession(userId, rawToken, subject, true);
    }

    private BizMockExamSession requireSession(Long userId, String rawToken, Integer subject,
                                              boolean markExpired) {
        Integer requestSubject = requireMockSubject(subject);
        if (rawToken == null || rawToken.isBlank()) {
            throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "考试会话不能为空");
        }
        String sessionToken = hashSessionToken(rawToken.trim());
        LocalDateTime now = LocalDateTime.now(clock);
        BizMockExamSession session;
        if (userId == null) {
            session = guestSessionStore.find(sessionToken, now);
        } else {
            try {
                session = sessionMapper.selectOne(new LambdaQueryWrapper<BizMockExamSession>()
                        .eq(BizMockExamSession::getSessionToken, sessionToken));
            } catch (BusinessException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new BusinessException(400, PERSIST_FAILED_PREFIX + "考试会话查询失败");
            }
        }
        if (session == null) {
            throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "考试会话不存在或已失效");
        }
        if (!Objects.equals(session.getUserId(), userId)) {
            throw new BusinessException(403, FORBIDDEN_PREFIX + "考试会话不属于当前用户");
        }
        if (!Objects.equals(session.getSubject(), requestSubject)) {
            throw new BusinessException(400, SUBJECT_MISMATCH_PREFIX + "考试科目与会话不一致");
        }
        if (!SESSION_ACTIVE.equals(session.getStatus())) {
            throw new BusinessException(400, STATE_INVALID_PREFIX + "考试会话已提交或已失效");
        }
        if (session.getExpiresAt() == null || !session.getExpiresAt().isAfter(now)) {
            if (userId == null) {
                if (markExpired) {
                    guestSessionStore.markExpired(sessionToken);
                }
            } else if (markExpired) {
                try {
                    sessionMapper.markExpiredIfActive(session.getId(), now);
                } catch (BusinessException e) {
                    throw e;
                } catch (RuntimeException e) {
                    throw new BusinessException(400, PERSIST_FAILED_PREFIX + "考试会话过期状态更新失败");
                }
            }
            throw new BusinessException(400, STATE_INVALID_PREFIX + "考试会话已过期，请重新开始");
        }
        return session;
    }

    private <T> void validateAnswerItems(
            Set<Long> expectedIds,
            List<T> answers,
            Function<T, Long> idReader,
            boolean requireAll) {
        if (answers == null || answers.isEmpty()) {
            throw new BusinessException(400, ANSWER_INVALID_PREFIX + "答题内容不能为空");
        }
        Set<Long> actualIds = new LinkedHashSet<>();
        for (T answer : answers) {
            Long questionId = answer == null ? null : idReader.apply(answer);
            if (questionId == null) {
                throw new BusinessException(400, ANSWER_INVALID_PREFIX + "题目编号不能为空");
            }
            if (!actualIds.add(questionId)) {
                throw new BusinessException(400, ANSWER_INVALID_PREFIX + "答题列表包含重复题目");
            }
            if (!expectedIds.contains(questionId)) {
                throw new BusinessException(400, QUESTION_NOT_IN_SESSION_PREFIX + "题目不属于当前考试");
            }
        }
        if (requireAll && actualIds.size() != expectedIds.size()) {
            throw new BusinessException(400, ANSWER_INVALID_PREFIX + "未提交当前考试的全部题目");
        }
    }

    private String writeQuestionIds(List<Long> questionIds) {
        try {
            return objectMapper.writeValueAsString(questionIds);
        } catch (Exception e) {
            throw new BusinessException(400, PERSIST_FAILED_PREFIX + "考试会话创建失败");
        }
    }

    private Set<Long> parseQuestionIds(String json) {
        if (json == null || json.isBlank()) {
            throw new BusinessException(400, SESSION_INVALID_PREFIX + "考试会话题目快照为空");
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            if (!root.isArray() || root.isEmpty()) {
                throw new BusinessException(400, SESSION_INVALID_PREFIX + "考试会话题目快照无效");
            }
            Set<Long> ids = new LinkedHashSet<>();
            for (JsonNode item : root) {
                if (!item.isIntegralNumber() || item.longValue() <= 0 || !ids.add(item.longValue())) {
                    throw new BusinessException(400, SESSION_INVALID_PREFIX + "考试会话题目快照无效");
                }
            }
            return ids;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(400, SESSION_INVALID_PREFIX + "考试会话题目快照无效");
        }
    }

    private String newSessionToken() {
        byte[] bytes = new byte[32];
        SESSION_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hashSessionToken(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                hex.append(String.format(Locale.ROOT, "%02x", value));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    public MockExamResultVO toResultVo(BizMockExam exam) {
        MockExamResultVO vo = new MockExamResultVO();
        vo.setId(exam.getId());
        vo.setSubject(exam.getSubject());
        vo.setScore(exam.getScore());
        vo.setTotalCount(exam.getTotalCount());
        vo.setCorrectCount(exam.getCorrectCount());
        vo.setDurationSec(exam.getDurationSec());
        vo.setPassed(exam.getScore() != null && exam.getScore() >= PASS_SCORE);
        vo.setCreateTime(exam.getCreateTime());
        vo.setDetails(parseDetails(exam.getDetailJson()));
        return vo;
    }

    private MockExamResultVO toResultVo(GradedExam graded, Long persistedId) {
        MockExamResultVO vo = new MockExamResultVO();
        vo.setId(persistedId);
        vo.setSubject(graded.subject());
        vo.setScore(graded.score());
        vo.setTotalCount(graded.total());
        vo.setCorrectCount(graded.correct());
        vo.setDurationSec(graded.durationSec());
        vo.setPassed(graded.score() >= PASS_SCORE);
        vo.setCreateTime(LocalDateTime.now());
        vo.setDetails(parseDetails(graded.detailJson()));
        return vo;
    }

    private List<MockExamDetailVO> parseDetails(String detailJson) {
        if (detailJson == null || detailJson.isBlank()) {
            return List.of();
        }
        try {
            JsonNode root = objectMapper.readTree(detailJson);
            if (root == null || !root.isArray()) {
                return List.of();
            }
            List<MockExamDetailVO> details = new ArrayList<>();
            for (JsonNode row : root) {
                if (row == null || !row.isObject()) {
                    continue;
                }
                MockExamDetailVO detail = new MockExamDetailVO();
                detail.setQuestionId(longOrNull(row, "questionId", "question_id"));
                detail.setUserAnswer(textOrNull(row, "userAnswer", "user_answer"));
                detail.setCorrectAnswer(textOrNull(row, "correctAnswer", "correct_answer"));
                detail.setCorrect(correctOrNull(row));
                detail.setTitle(textOrNull(row, "title"));
                detail.setAnalysis(textOrNull(row, "analysis"));
                detail.setChapter(textOrNull(row, "chapter"));
                details.add(detail);
            }
            return details;
        } catch (Exception e) {
            return List.of();
        }
    }

    private Long longOrNull(JsonNode row, String... names) {
        JsonNode value = firstNonNullField(row, names);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.isIntegralNumber() || value.isTextual() ? value.asText() : null;
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String textOrNull(JsonNode row, String... names) {
        JsonNode value = firstNonNullField(row, names);
        if (value == null || value.isNull() || !value.isValueNode()) {
            return null;
        }
        String text = value.asText();
        return text == null || text.isBlank() ? null : text;
    }

    private Boolean correctOrNull(JsonNode row) {
        JsonNode correct = firstNonNullField(row, "correct");
        if (correct != null && correct.isBoolean()) {
            return correct.booleanValue();
        }
        JsonNode right = firstNonNullField(row, "right");
        return right != null && right.isBoolean() ? right.booleanValue() : null;
    }

    private JsonNode firstNonNullField(JsonNode row, String... names) {
        for (String name : names) {
            JsonNode value = row.get(name);
            if (value != null && !value.isNull()) {
                return value;
            }
        }
        return null;
    }

    public Page<BizMockExam> pageRecords(SecurityUser u, long current, long size, Integer subject) {
        if (subject != null) {
            requireMockSubject(subject);
        }
        LambdaQueryWrapper<BizMockExam> q = new LambdaQueryWrapper<>();
        if (Roles.STUDENT.equals(u.getRoleCode())) {
            q.eq(BizMockExam::getUserId, u.getId());
        } else if (Roles.COACH.equals(u.getRoleCode())) {
            SysCoach c = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>()
                    .eq(SysCoach::getUserId, u.getId()));
            if (c == null) {
                return emptyPage(current, size);
            }
            List<SysStudent> studs = studentMapper.selectList(new LambdaQueryWrapper<SysStudent>()
                    .eq(SysStudent::getCoachId, c.getId()));
            Set<Long> uids = studs.stream().map(SysStudent::getUserId).collect(Collectors.toSet());
            if (uids.isEmpty()) {
                return emptyPage(current, size);
            }
            q.in(BizMockExam::getUserId, uids);
        } else {
            throw new BusinessException("无权查看考试记录");
        }
        if (subject != null) {
            q.eq(BizMockExam::getSubject, subject);
        }
        q.orderByDesc(BizMockExam::getId);
        return mockExamMapper.selectPage(new Page<>(current, size), q);
    }

    private Page<BizMockExam> emptyPage(long current, long size) {
        Page<BizMockExam> p = new Page<>(current, size, 0);
        p.setRecords(List.of());
        return p;
    }

    private GradedExam grade(MockSubmitRequest req) {
        Map<Long, BizQuestion> map = fetchQuestionMap(req.getSubject(),
                req.getAnswers().stream().map(MockSubmitRequest.AnswerItem::getQuestionId).toList());
        int correct = 0;
        List<WrongAnswer> wrongAnswers = new ArrayList<>();
        com.fasterxml.jackson.databind.node.ArrayNode detail = objectMapper.createArrayNode();
        for (MockSubmitRequest.AnswerItem item : req.getAnswers()) {
            BizQuestion q = QuestionQueryService.questionById(map, item.getQuestionId());
            if (q == null) {
                throw new BusinessException(400, QUESTION_NOT_FOUND_PREFIX + "题目不存在: " + item.getQuestionId());
            }
            boolean ok = isCorrectAnswer(item.getUserAnswer(), q.getAnswer());
            if (ok) {
                correct++;
            } else {
                wrongAnswers.add(new WrongAnswer(q.getId(),
                        safeWrongAnswer(item.getUserAnswer()), q.getAnswer()));
            }
            var row = detail.addObject();
            row.put("questionId", q.getId());
            row.put("userAnswer", item.getUserAnswer() == null ? "" : item.getUserAnswer());
            row.put("correctAnswer", q.getAnswer());
            row.put("right", ok);
            row.put("correct", ok);
            row.put("title", q.getTitle());
            row.put("analysis", q.getAnalysis());
            row.put("chapter", q.getChapter());
        }
        int total = req.getAnswers().size();
        int score = total == 0 ? 0 : (int) Math.round(correct * 100.0 / total);
        return new GradedExam(req.getSubject(), score, total, correct, req.getDurationSec(),
                detail.toString(), wrongAnswers);
    }

    private int countWrong(Integer subject, List<MockProgressRequest.AnswerItem> answers) {
        Map<Long, BizQuestion> map = fetchQuestionMap(subject,
                answers.stream().map(MockProgressRequest.AnswerItem::getQuestionId).toList());
        int wrong = 0;
        for (MockProgressRequest.AnswerItem item : answers) {
            BizQuestion q = QuestionQueryService.questionById(map, item.getQuestionId());
            if (q == null) {
                throw new BusinessException(400, QUESTION_NOT_FOUND_PREFIX + "题目不存在: " + item.getQuestionId());
            }
            boolean ok = isCorrectAnswer(item.getUserAnswer(), q.getAnswer());
            if (!ok) {
                wrong++;
            }
        }
        return wrong;
    }

    private Map<Long, BizQuestion> fetchQuestionMap(Integer subject, Collection<Long> questionIds) {
        Set<Long> ids = new HashSet<>(questionIds == null ? Set.of() : questionIds);
        Map<Long, BizQuestion> map;
        try {
            map = questionQueryService.mapByIds(ids);
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new BusinessException(400, PERSIST_FAILED_PREFIX + "题目查询失败");
        }
        for (Long questionId : ids) {
            BizQuestion q = QuestionQueryService.questionById(map, questionId);
            if (q == null || !Objects.equals(q.getSubject(), subject)) {
                throw new BusinessException(400, QUESTION_NOT_FOUND_PREFIX + "题目无效: " + questionId);
            }
        }
        return map;
    }

    private int maxWrong(Integer subject) {
        int total = requiredSimulationCount(subject);
        int requiredCorrect = (int) Math.ceil(total * PASS_SCORE / 100.0);
        return total - requiredCorrect;
    }

    private void upsertWrong(Long userId, WrongAnswer wrong, LocalDateTime now) {
        int affected;
        try {
            affected = wrongBookMapper.upsertWrongBook(userId, wrong.questionId(),
                    wrong.userAnswer(), wrong.correctAnswer(), now);
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new BusinessException(400, PERSIST_FAILED_PREFIX + "错题记录保存失败");
        }
        if (affected != 1 && affected != 2) {
            throw new BusinessException(400, PERSIST_FAILED_PREFIX + "错题记录保存失败");
        }
    }

    private String normalizeAnswer(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim().toUpperCase(Locale.ROOT);
        if (s.isEmpty() || !s.matches("[A-D]+")) {
            return null;
        }
        char[] arr = s.toCharArray();
        Arrays.sort(arr);
        return new String(arr);
    }

    private String safeWrongAnswer(String raw) {
        String value = raw == null ? "INVALID" : raw.trim().toUpperCase(Locale.ROOT);
        if (value.isEmpty()) {
            value = "INVALID";
        }
        return value.substring(0, Math.min(value.length(), 32));
    }

    private boolean isCorrectAnswer(String userAnswer, String correctAnswer) {
        String normalizedUserAnswer = normalizeAnswer(userAnswer);
        String normalizedCorrectAnswer = normalizeAnswer(correctAnswer);
        return normalizedUserAnswer != null
                && normalizedCorrectAnswer != null
                && normalizedUserAnswer.equals(normalizedCorrectAnswer);
    }

    /**
     * Validates anti-cheat and ownership boundaries before AI question tutoring is permitted.
     */
    @Transactional(readOnly = true)
    public void validateTutorAccess(
            SecurityUser user,
            boolean publicEndpoint,
            String sourceContext,
            String sessionId,
            Long examId,
            Long questionId) {
        if (questionId == null) {
            throw new BusinessException(400, QUESTION_NOT_FOUND_PREFIX + "题目编号不能为空");
        }
        String context = sourceContext == null ? "" : sourceContext.trim().toUpperCase(Locale.ROOT);
        if (!"PRACTICE_FEEDBACK".equals(context) && !"EXAM_RESULT".equals(context) && !"WRONG_BOOK".equals(context)) {
            throw new BusinessException(400, "EXAM_TUTOR_CONTEXT_INVALID: 不支持的讲题场景");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        Long authenticatedUserId = (user != null && user.getId() != null) ? user.getId() : null;

        // Global anti-cheat red line: an authenticated user with an active SIMULATION containing questionId
        // is strictly blocked regardless of sourceContext or endpoint.
        if (authenticatedUserId != null) {
            assertNoActiveSimulationContains(authenticatedUserId, questionId, now);
        }

        if ("PRACTICE_FEEDBACK".equals(context)) {
            if (sessionId == null || sessionId.isBlank()) {
                throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "缺少有效的练习会话");
            }
            BizMockExamSession session = findSessionForTutor(publicEndpoint ? null : authenticatedUserId,
                    publicEndpoint, sessionId, now);
            if (session == null) {
                throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "考试会话不存在或已失效");
            }
            if (!publicEndpoint && !Objects.equals(session.getUserId(), authenticatedUserId)) {
                throw new BusinessException(403, FORBIDDEN_PREFIX + "考试会话不属于当前用户");
            }
            if ("SIMULATION".equalsIgnoreCase(session.getMode())) {
                throw new BusinessException(400,
                        TUTOR_FORBIDDEN_SIMULATION_CODE + ": 实战模拟交卷前暂不支持 AI 讲题，交卷后可一键复盘");
            }
            if (!SESSION_ACTIVE.equals(session.getStatus())
                    || session.getExpiresAt() == null || !session.getExpiresAt().isAfter(now)) {
                throw new BusinessException(400, STATE_INVALID_PREFIX + "练习会话已结束或已过期");
            }
            if (!parseQuestionIds(session.getQuestionIdsJson()).contains(questionId)) {
                throw new BusinessException(400, QUESTION_NOT_IN_SESSION_PREFIX + "题目不属于当前练习会话");
            }
            return;
        }

        if ("EXAM_RESULT".equals(context)) {
            if (publicEndpoint) {
                // Strict no-backdoor policy: guest EXAM_RESULT MUST provide a valid SUBMITTED guest sessionId.
                if (sessionId == null || sessionId.isBlank()) {
                    throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "公开交卷复盘必须提供有效的考试会话编号");
                }
                BizMockExamSession session = guestSessionStore.find(hashSessionToken(sessionId.trim()), now);
                if (session == null) {
                    throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "考试会话不存在或已过期");
                }
                if (SESSION_ACTIVE.equals(session.getStatus()) && "SIMULATION".equalsIgnoreCase(session.getMode())) {
                    throw new BusinessException(400,
                            TUTOR_FORBIDDEN_SIMULATION_CODE + ": 实战模拟交卷前暂不支持 AI 讲题，交卷后可一键复盘");
                }
                if (!SESSION_SUBMITTED.equals(session.getStatus())) {
                    throw new BusinessException(400, STATE_INVALID_PREFIX + "请先交卷后再使用 AI 讲题复盘");
                }
                if (!parseQuestionIds(session.getQuestionIdsJson()).contains(questionId)) {
                    throw new BusinessException(400, QUESTION_NOT_IN_SESSION_PREFIX + "题目不属于当前交卷记录");
                }
                return;
            }
            if (authenticatedUserId == null) {
                throw new BusinessException(401, FORBIDDEN_PREFIX + "请先登录");
            }
            if (examId != null) {
                BizMockExam exam = loadOwnedExam(authenticatedUserId, examId);
                boolean matched = parseDetails(exam.getDetailJson()).stream()
                        .anyMatch(d -> Objects.equals(d.getQuestionId(), questionId));
                if (!matched) {
                    throw new BusinessException(400, QUESTION_NOT_IN_SESSION_PREFIX + "题目不属于当前交卷记录");
                }
                return;
            }
            if (sessionId != null && !sessionId.isBlank()) {
                BizMockExamSession session = findSessionForTutor(authenticatedUserId, false, sessionId, now);
                if (session == null) {
                    throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "考试会话不存在或已失效");
                }
                if (!Objects.equals(session.getUserId(), authenticatedUserId)) {
                    throw new BusinessException(403, FORBIDDEN_PREFIX + "考试会话不属于当前用户");
                }
                if (SESSION_ACTIVE.equals(session.getStatus()) && "SIMULATION".equalsIgnoreCase(session.getMode())) {
                    throw new BusinessException(400,
                            TUTOR_FORBIDDEN_SIMULATION_CODE + ": 实战模拟交卷前暂不支持 AI 讲题，交卷后可一键复盘");
                }
                if (!SESSION_SUBMITTED.equals(session.getStatus())) {
                    throw new BusinessException(400, STATE_INVALID_PREFIX + "请先交卷后再使用 AI 讲题复盘");
                }
                if (!parseQuestionIds(session.getQuestionIdsJson()).contains(questionId)) {
                    throw new BusinessException(400, QUESTION_NOT_IN_SESSION_PREFIX + "题目不属于当前交卷记录");
                }
                return;
            }
            throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "请提供有效的考试记录编号或已交卷会话编号");
        }

        // WRONG_BOOK
        if (publicEndpoint || authenticatedUserId == null) {
            throw new BusinessException(400, FORBIDDEN_PREFIX + "错题本 AI 讲题需要学员登录");
        }
    }

    @Transactional(readOnly = true)
    public SubmittedGuestSession loadSubmittedGuestSession(String rawSessionId) {
        if (rawSessionId == null || rawSessionId.isBlank()) {
            throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "考试会话不能为空");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        BizMockExamSession session = guestSessionStore.find(hashSessionToken(rawSessionId.trim()), now);
        if (session == null) {
            throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "考试会话不存在或已失效");
        }
        if (!SESSION_SUBMITTED.equals(session.getStatus())) {
            throw new BusinessException(400, STATE_INVALID_PREFIX + "考试尚未交卷，无法生成交卷复盘");
        }
        return new SubmittedGuestSession(
                session.getSubject(),
                session.getMode(),
                List.copyOf(parseQuestionIds(session.getQuestionIdsJson())),
                session.getSubmittedAt());
    }

    @Transactional(readOnly = true)
    public BizMockExam loadOwnedExam(Long userId, Long examId) {
        if (userId == null || examId == null) {
            throw new BusinessException(400, FORBIDDEN_PREFIX + "考试记录参数无效");
        }
        BizMockExam exam = mockExamMapper.selectById(examId);
        if (exam == null || !Objects.equals(exam.getUserId(), userId)) {
            throw new BusinessException(400, FORBIDDEN_PREFIX + "考试记录不存在或无权访问");
        }
        return exam;
    }

    public List<MockExamDetailVO> parseExamDetails(String detailJson) {
        return parseDetails(detailJson);
    }

    /**
     * 批量补全历史/种子模考记录 detailJson 中缺失的题干、正确答案与解析（零 N+1，仅内存回填响应）。
     */
    public void hydrateRecordDetails(List<BizMockExam> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        Set<Long> missingIds = new HashSet<>();
        List<com.fasterxml.jackson.databind.node.ArrayNode> parsedArrays = new ArrayList<>(records.size());
        for (BizMockExam record : records) {
            if (record == null || record.getDetailJson() == null || record.getDetailJson().isBlank()) {
                parsedArrays.add(null);
                continue;
            }
            try {
                JsonNode root = objectMapper.readTree(record.getDetailJson());
                if (root == null || !root.isArray()) {
                    parsedArrays.add(null);
                    continue;
                }
                com.fasterxml.jackson.databind.node.ArrayNode arr =
                        (com.fasterxml.jackson.databind.node.ArrayNode) root;
                boolean needsHydration = false;
                for (JsonNode node : arr) {
                    if (node == null || !node.isObject()) {
                        continue;
                    }
                    String title = textOrNull(node, "title");
                    String correctAnswer = textOrNull(node, "correctAnswer", "correct_answer");
                    if (title == null || correctAnswer == null) {
                        Long qid = longOrNull(node, "questionId", "question_id", "qid");
                        if (qid != null && qid > 0) {
                            missingIds.add(qid);
                            needsHydration = true;
                        }
                    }
                }
                parsedArrays.add(needsHydration ? arr : null);
            } catch (Exception ignored) {
                parsedArrays.add(null);
            }
        }
        if (missingIds.isEmpty()) {
            return;
        }
        Map<Long, BizQuestion> questionMap;
        try {
            questionMap = questionQueryService.mapByIds(missingIds);
        } catch (RuntimeException ignored) {
            return;
        }
        for (int i = 0; i < records.size(); i++) {
            com.fasterxml.jackson.databind.node.ArrayNode arr = parsedArrays.get(i);
            if (arr == null) {
                continue;
            }
            boolean changed = false;
            for (JsonNode node : arr) {
                if (!(node instanceof com.fasterxml.jackson.databind.node.ObjectNode obj)) {
                    continue;
                }
                Long qid = longOrNull(obj, "questionId", "question_id", "qid");
                if (qid != null && obj.get("questionId") == null) {
                    obj.put("questionId", qid);
                    changed = true;
                }
                if (obj.get("userAnswer") == null) {
                    String altUser = textOrNull(obj, "user_answer", "answer");
                    if (altUser != null) {
                        obj.put("userAnswer", altUser);
                        changed = true;
                    }
                }
                if (obj.get("correct") == null) {
                    JsonNode rightNode = firstNonNullField(obj, "right", "isCorrect", "is_correct");
                    if (rightNode != null && rightNode.isBoolean()) {
                        obj.put("correct", rightNode.booleanValue());
                        changed = true;
                    }
                }
                BizQuestion q = qid == null ? null : QuestionQueryService.questionById(questionMap, qid);
                if (q == null) {
                    continue;
                }
                if (textOrNull(obj, "title") == null && q.getTitle() != null) {
                    obj.put("title", q.getTitle());
                    changed = true;
                }
                if (textOrNull(obj, "correctAnswer", "correct_answer") == null && q.getAnswer() != null) {
                    obj.put("correctAnswer", q.getAnswer());
                    changed = true;
                }
                if (textOrNull(obj, "analysis") == null && q.getAnalysis() != null) {
                    obj.put("analysis", q.getAnalysis());
                    changed = true;
                }
                if (textOrNull(obj, "chapter") == null && q.getChapter() != null) {
                    obj.put("chapter", q.getChapter());
                    changed = true;
                }
            }
            if (changed) {
                records.get(i).setDetailJson(arr.toString());
            }
        }
    }

    private void assertNoActiveSimulationContains(Long userId, Long questionId, LocalDateTime now) {
        List<BizMockExamSession> activeSimulations = sessionMapper.selectList(
                new LambdaQueryWrapper<BizMockExamSession>()
                        .eq(BizMockExamSession::getUserId, userId)
                        .eq(BizMockExamSession::getStatus, SESSION_ACTIVE)
                        .eq(BizMockExamSession::getMode, "SIMULATION")
                        .gt(BizMockExamSession::getExpiresAt, now));
        if (activeSimulations == null || activeSimulations.isEmpty()) {
            return;
        }
        for (BizMockExamSession activeSim : activeSimulations) {
            if (activeSim == null) {
                continue;
            }
            if (activeSim.getExpiresAt() != null && !activeSim.getExpiresAt().isAfter(now)) {
                continue;
            }
            if (parseQuestionIds(activeSim.getQuestionIdsJson()).contains(questionId)) {
                throw new BusinessException(400,
                        TUTOR_FORBIDDEN_SIMULATION_CODE + ": 实战模拟交卷前暂不支持 AI 讲题，交卷后可一键复盘");
            }
        }
    }

    private BizMockExamSession findSessionForTutor(
            Long userId,
            boolean publicEndpoint,
            String rawSessionId,
            LocalDateTime now) {
        String hashed = hashSessionToken(rawSessionId.trim());
        if (publicEndpoint || userId == null) {
            return guestSessionStore.find(hashed, now);
        }
        return sessionMapper.selectOne(new LambdaQueryWrapper<BizMockExamSession>()
                .eq(BizMockExamSession::getSessionToken, hashed));
    }

    /**
     * Guest sessions are deliberately process-local: they carry only the
     * server-owned snapshot and never reach the exam-session table. The hard
     * cap and expiry retention keep abandoned browser sessions bounded.
     */
    private static final class GuestSessionStore {
        private final Map<String, BizMockExamSession> sessions = new LinkedHashMap<>();

        synchronized void put(BizMockExamSession session, LocalDateTime now) {
            purge(now);
            if (sessions.size() >= MAX_GUEST_SESSION_COUNT) {
                Iterator<String> iterator = sessions.keySet().iterator();
                if (iterator.hasNext()) {
                    iterator.next();
                    iterator.remove();
                }
            }
            sessions.put(session.getSessionToken(), session);
        }

        synchronized BizMockExamSession find(String sessionToken, LocalDateTime now) {
            purge(now);
            return sessions.get(sessionToken);
        }

        synchronized void markExpired(String sessionToken) {
            BizMockExamSession session = sessions.get(sessionToken);
            if (session != null && SESSION_ACTIVE.equals(session.getStatus())) {
                session.setStatus(SESSION_EXPIRED);
            }
        }

        synchronized void claim(String sessionToken, LocalDateTime now) {
            purge(now);
            BizMockExamSession session = sessions.get(sessionToken);
            if (session == null) {
                throw new BusinessException(400, SESSION_NOT_FOUND_PREFIX + "考试会话不存在或已失效");
            }
            if (!SESSION_ACTIVE.equals(session.getStatus())) {
                throw new BusinessException(400, STATE_INVALID_PREFIX + "考试会话已提交或已失效");
            }
            if (session.getExpiresAt() == null || !session.getExpiresAt().isAfter(now)) {
                session.setStatus(SESSION_EXPIRED);
                throw new BusinessException(400, STATE_INVALID_PREFIX + "考试会话已过期，请重新开始");
            }
            session.setStatus(SESSION_SUBMITTED);
            session.setSubmittedAt(now);
        }

        private void purge(LocalDateTime now) {
            Iterator<Map.Entry<String, BizMockExamSession>> iterator = sessions.entrySet().iterator();
            while (iterator.hasNext()) {
                BizMockExamSession session = iterator.next().getValue();
                if (session == null || session.getExpiresAt() == null) {
                    iterator.remove();
                    continue;
                }
                LocalDateTime retainUntil = session.getExpiresAt().plusMinutes(GUEST_SESSION_RETENTION_MINUTES);
                if (SESSION_SUBMITTED.equals(session.getStatus()) && session.getSubmittedAt() != null) {
                    LocalDateTime submittedUntil = session.getSubmittedAt().plusMinutes(GUEST_SUBMITTED_RETENTION_MINUTES);
                    if (submittedUntil.isAfter(retainUntil)) {
                        retainUntil = submittedUntil;
                    }
                }
                if (!retainUntil.isAfter(now)) {
                    iterator.remove();
                }
            }
        }
    }

    public record SubmittedGuestSession(
            Integer subject,
            String mode,
            List<Long> questionIds,
            LocalDateTime submittedAt
    ) {
    }

    private record WrongAnswer(Long questionId, String userAnswer, String correctAnswer) {
    }

    private record GradedExam(
            Integer subject,
            int score,
            int total,
            int correct,
            Integer durationSec,
            String detailJson,
            List<WrongAnswer> wrongAnswers
    ) {
    }

    private record Submission(BizMockExamSession session, GradedExam graded) {
    }
}
