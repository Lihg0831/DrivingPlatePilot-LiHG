package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.MockExamDetailVO;
import com.jiakao.ydt.dto.MockExamResultVO;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 模拟考试结果装配与历史复盘补全服务。
 */
@Service
public class MockExamHistoryHydrator {

    static final int PASS_SCORE = 90;
    static final String INVALID_SUBJECT_MESSAGE = "EXAM_SUBJECT_INVALID: 只支持科目一和科目四";
    static final String FORBIDDEN_PREFIX = "EXAM_FORBIDDEN: ";
    static final String SESSION_INVALID_PREFIX = "EXAM_SESSION_INVALID: ";
    static final String ANSWER_INVALID_PREFIX = "EXAM_ANSWER_INVALID: ";
    static final String QUESTION_NOT_IN_SESSION_PREFIX = "EXAM_QUESTION_NOT_IN_SESSION: ";

    private final QuestionQueryService questionQueryService;
    private final BizMockExamMapper mockExamMapper;
    private final SysCoachMapper coachMapper;
    private final SysStudentMapper studentMapper;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public MockExamHistoryHydrator(
            QuestionQueryService questionQueryService,
            BizMockExamMapper mockExamMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            ObjectMapper objectMapper) {
        this(questionQueryService, mockExamMapper, coachMapper, studentMapper, objectMapper, Clock.systemDefaultZone());
    }

    public MockExamHistoryHydrator(
            QuestionQueryService questionQueryService,
            BizMockExamMapper mockExamMapper,
            SysCoachMapper coachMapper,
            SysStudentMapper studentMapper,
            ObjectMapper objectMapper,
            Clock clock) {
        this.questionQueryService = questionQueryService;
        this.mockExamMapper = mockExamMapper;
        this.coachMapper = coachMapper;
        this.studentMapper = studentMapper;
        this.objectMapper = objectMapper;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
    }

    static Integer requireMockSubject(Integer subject) {
        if (!Integer.valueOf(1).equals(subject) && !Integer.valueOf(4).equals(subject)) {
            throw new BusinessException(400, INVALID_SUBJECT_MESSAGE);
        }
        return subject;
    }

    static int requiredSimulationCount(Integer subject) {
        Integer mockSubject = requireMockSubject(subject);
        if (Integer.valueOf(1).equals(mockSubject)) return 100;
        if (Integer.valueOf(4).equals(mockSubject)) return 50;
        throw new BusinessException(400, INVALID_SUBJECT_MESSAGE);
    }

    Set<Long> parseQuestionIds(String json) {
        if (json == null || json.isBlank()) throw new BusinessException(400, SESSION_INVALID_PREFIX + "考试会话题目快照为空");
        try {
            JsonNode root = objectMapper.readTree(json);
            if (!root.isArray() || root.isEmpty()) throw new BusinessException(400, SESSION_INVALID_PREFIX + "考试会话题目快照无效");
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

    static <T> void validateAnswerItems(Set<Long> expectedIds, List<T> answers, Function<T, Long> idReader, boolean requireAll) {
        if (answers == null || answers.isEmpty()) throw new BusinessException(400, ANSWER_INVALID_PREFIX + "答题内容不能为空");
        Set<Long> actualIds = new LinkedHashSet<>();
        for (T answer : answers) {
            Long questionId = answer == null ? null : idReader.apply(answer);
            if (questionId == null) throw new BusinessException(400, ANSWER_INVALID_PREFIX + "题目编号不能为空");
            if (!actualIds.add(questionId)) throw new BusinessException(400, ANSWER_INVALID_PREFIX + "答题列表包含重复题目");
            if (!expectedIds.contains(questionId)) throw new BusinessException(400, QUESTION_NOT_IN_SESSION_PREFIX + "题目不属于当前考试");
        }
        if (requireAll && actualIds.size() != expectedIds.size()) throw new BusinessException(400, ANSWER_INVALID_PREFIX + "未提交当前考试的全部题目");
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

    public MockExamResultVO toGuestResultVo(
            Integer subject,
            int score,
            int total,
            int correct,
            Integer durationSec,
            String detailJson) {
        MockExamResultVO vo = new MockExamResultVO();
        vo.setId(null);
        vo.setSubject(subject);
        vo.setScore(score);
        vo.setTotalCount(total);
        vo.setCorrectCount(correct);
        vo.setDurationSec(durationSec);
        vo.setPassed(score >= PASS_SCORE);
        vo.setCreateTime(LocalDateTime.now(clock));
        vo.setDetails(parseDetails(detailJson));
        return vo;
    }

    public List<MockExamDetailVO> parseExamDetails(String detailJson) {
        return parseDetails(detailJson);
    }

    List<MockExamDetailVO> parseDetails(String detailJson) {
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

    /**
     * 批量补全历史/种子模考记录 detailJson 中缺失的题干、正确答案与解析（零 N+1，仅内存回填响应）。
     */
    public void hydrateRecordDetails(List<BizMockExam> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        Set<Long> missingIds = new HashSet<>();
        List<ArrayNode> parsedArrays = new ArrayList<>(records.size());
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
                ArrayNode arr = (ArrayNode) root;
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
            ArrayNode arr = parsedArrays.get(i);
            if (arr == null) {
                continue;
            }
            boolean changed = false;
            for (JsonNode node : arr) {
                if (!(node instanceof ObjectNode obj)) {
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

    private Page<BizMockExam> emptyPage(long current, long size) {
        Page<BizMockExam> p = new Page<>(current, size, 0);
        p.setRecords(List.of());
        return p;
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
}
