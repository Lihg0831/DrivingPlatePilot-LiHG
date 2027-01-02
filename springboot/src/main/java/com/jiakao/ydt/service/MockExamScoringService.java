package com.jiakao.ydt.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.jiakao.ydt.alert.event.MockExamSubmittedEvent;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.MockAnswerCheckRequest;
import com.jiakao.ydt.dto.MockAnswerCheckVO;
import com.jiakao.ydt.dto.MockExamResultVO;
import com.jiakao.ydt.dto.MockProgressRequest;
import com.jiakao.ydt.dto.MockProgressVO;
import com.jiakao.ydt.dto.MockSubmitRequest;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizMockExamSession;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.jiakao.ydt.service.MockExamHistoryHydrator.PASS_SCORE;
import static com.jiakao.ydt.service.MockExamHistoryHydrator.requireMockSubject;
import static com.jiakao.ydt.service.MockExamSessionService.ANSWER_INVALID_PREFIX;
import static com.jiakao.ydt.service.MockExamSessionService.MODE_INVALID_PREFIX;
import static com.jiakao.ydt.service.MockExamSessionService.MODE_SMART_DRILL;
import static com.jiakao.ydt.service.MockExamSessionService.PERSIST_FAILED_PREFIX;
import static com.jiakao.ydt.service.MockExamSessionService.QUESTION_NOT_FOUND_PREFIX;
import static com.jiakao.ydt.service.MockExamSessionService.QUESTION_NOT_IN_SESSION_PREFIX;

/**
 * 模拟考试判题评分、逐题答案检查、交卷落库与错题本写入服务。
 */
@Service
public class MockExamScoringService {

    private final QuestionQueryService questionQueryService;
    private final BizMockExamMapper mockExamMapper;
    private final BizWrongBookMapper wrongBookMapper;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final MockExamSessionService sessionService;
    private final MockExamHistoryHydrator historyHydrator;
    private final Clock clock;

    @Autowired
    public MockExamScoringService(
            QuestionQueryService questionQueryService,
            BizMockExamMapper mockExamMapper,
            BizWrongBookMapper wrongBookMapper,
            ObjectMapper objectMapper,
            ApplicationEventPublisher eventPublisher,
            MockExamSessionService sessionService,
            MockExamHistoryHydrator historyHydrator) {
        this(
                questionQueryService,
                mockExamMapper,
                wrongBookMapper,
                objectMapper,
                eventPublisher,
                sessionService,
                historyHydrator,
                Clock.systemDefaultZone());
    }

    public MockExamScoringService(
            QuestionQueryService questionQueryService,
            BizMockExamMapper mockExamMapper,
            BizWrongBookMapper wrongBookMapper,
            ObjectMapper objectMapper,
            ApplicationEventPublisher eventPublisher,
            MockExamSessionService sessionService,
            MockExamHistoryHydrator historyHydrator,
            Clock clock) {
        this.questionQueryService = questionQueryService;
        this.mockExamMapper = mockExamMapper;
        this.wrongBookMapper = wrongBookMapper;
        this.objectMapper = objectMapper;
        this.eventPublisher = eventPublisher;
        this.sessionService = sessionService;
        this.historyHydrator = historyHydrator;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
    }

    @Transactional(rollbackFor = Exception.class)
    public MockProgressVO progress(Long userId, MockProgressRequest req) {
        if (req == null) {
            throw new BusinessException(400, ANSWER_INVALID_PREFIX + "答题进度不能为空");
        }
        requireMockSubject(req.getSubject());
        BizMockExamSession session = sessionService.requireSession(userId, req.getSessionId(), req.getSubject());
        Set<Long> expectedIds = sessionService.parseQuestionIds(session.getQuestionIdsJson());
        sessionService.validateAnswerItems(expectedIds, req.getAnswers(), MockProgressRequest.AnswerItem::getQuestionId, false);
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
        BizMockExamSession session = sessionService.requireSession(userId, req.getSessionId(), req.getSubject(), false);
        String mode = session.getMode() == null ? "" : session.getMode().trim().toUpperCase(Locale.ROOT);
        if ("SIMULATION".equals(mode)) {
            throw new BusinessException(400, MODE_INVALID_PREFIX + "实战模拟考试不支持逐题答案检查");
        }
        if (!"RANDOM".equals(mode) && !"SEQUENTIAL".equals(mode) && !MODE_SMART_DRILL.equals(mode)) {
            throw new BusinessException(400, MODE_INVALID_PREFIX + "当前考试模式不支持逐题答案检查");
        }

        Set<Long> expectedIds = sessionService.parseQuestionIds(session.getQuestionIdsJson());
        if (req.getQuestionId() == null || !expectedIds.contains(req.getQuestionId())) {
            throw new BusinessException(400, QUESTION_NOT_IN_SESSION_PREFIX + "题目不属于当前考试");
        }
        Map<Long, BizQuestion> questionMap = fetchQuestionMap(req.getSubject(), List.of(req.getQuestionId()));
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

    @Transactional(rollbackFor = Exception.class)
    public MockExamResultVO submitGuest(MockSubmitRequest req) {
        Submission submission = prepareSubmission(null, req);
        sessionService.claimSession(submission.session());
        GradedExam graded = submission.graded();
        return historyHydrator.toGuestResultVo(
                graded.subject(),
                graded.score(),
                graded.total(),
                graded.correct(),
                graded.durationSec(),
                graded.detailJson());
    }

    @Transactional(rollbackFor = Exception.class)
    public BizMockExam submit(Long userId, MockSubmitRequest req) {
        Submission submission = prepareSubmission(userId, req);
        sessionService.claimSession(submission.session());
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
        BizMockExamSession session = sessionService.requireSession(userId, req.getSessionId(), req.getSubject());
        Set<Long> expectedIds = sessionService.parseQuestionIds(session.getQuestionIdsJson());
        sessionService.validateAnswerItems(expectedIds, req.getAnswers(), MockSubmitRequest.AnswerItem::getQuestionId, true);
        return new Submission(session, grade(req));
    }

    private GradedExam grade(MockSubmitRequest req) {
        Map<Long, BizQuestion> map = fetchQuestionMap(req.getSubject(),
                req.getAnswers().stream().map(MockSubmitRequest.AnswerItem::getQuestionId).toList());
        int correct = 0;
        List<WrongAnswer> wrongAnswers = new ArrayList<>();
        ArrayNode detail = objectMapper.createArrayNode();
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
            if (!isCorrectAnswer(item.getUserAnswer(), q.getAnswer())) {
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
        int total = sessionService.requiredSimulationCount(subject);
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
        if (raw == null) return null;
        String s = raw.trim().toUpperCase(Locale.ROOT);
        if (s.isEmpty() || !s.matches("[A-D]+")) return null;
        char[] arr = s.toCharArray();
        Arrays.sort(arr);
        return new String(arr);
    }

    private String safeWrongAnswer(String raw) {
        String value = raw == null ? "INVALID" : raw.trim().toUpperCase(Locale.ROOT);
        if (value.isEmpty()) value = "INVALID";
        return value.substring(0, Math.min(value.length(), 32));
    }

    private boolean isCorrectAnswer(String userAnswer, String correctAnswer) {
        String normalizedUserAnswer = normalizeAnswer(userAnswer);
        String normalizedCorrectAnswer = normalizeAnswer(correctAnswer);
        return normalizedUserAnswer != null
                && normalizedCorrectAnswer != null
                && normalizedUserAnswer.equals(normalizedCorrectAnswer);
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
            List<WrongAnswer> wrongAnswers) {
    }

    private record Submission(BizMockExamSession session, GradedExam graded) {
    }
}
