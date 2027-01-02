package com.jiakao.ydt.agent.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.service.QuestionQueryService;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Reads and aggregates the current student's theory mock-exam history.
 */
@Component
public class MockExamStatsTool implements DrivingAgentTool {

    public static final String NAME = "MOCK_EXAM_STATS";
    private static final List<Integer> SUPPORTED_SUBJECTS = List.of(1, 4);
    /** 缺省窗口：与 {@code StudentAgentScopeResolver.DEFAULT_PERIOD_DAYS} 同值（数据长期不更新时取满上限）。 */
    private static final int DEFAULT_WINDOW_DAYS = 365;
    private static final int MAX_RECENT_SCORES = 10;
    private static final int MAX_WRONG_QUESTION_IDS = 20;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final BizMockExamMapper mockExamMapper;
    private final QuestionQueryService questionQueryService;

    public MockExamStatsTool(BizMockExamMapper mockExamMapper, QuestionQueryService questionQueryService) {
        this.mockExamMapper = mockExamMapper;
        this.questionQueryService = questionQueryService;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Stats execute(DrivingAgentToolContext context) {
        Integer subject = requireSubject(context);
        int windowDays = boundedWindowDays(context.request().windowDays());
        LocalDateTime cutoff = LocalDateTime.now().minusDays(windowDays);
        LambdaQueryWrapper<BizMockExam> query = new LambdaQueryWrapper<BizMockExam>()
                .eq(BizMockExam::getUserId, context.userId())
                .eq(BizMockExam::getSubject, subject)
                .ge(BizMockExam::getCreateTime, cutoff)
                .orderByAsc(BizMockExam::getCreateTime);

        List<BizMockExam> exams = mockExamMapper.selectList(query).stream()
                .filter(Objects::nonNull)
                .filter(exam -> Objects.equals(exam.getUserId(), context.userId()))
                .filter(exam -> Objects.equals(exam.getSubject(), subject))
                .filter(exam -> exam.getCreateTime() == null || !exam.getCreateTime().isBefore(cutoff))
                .sorted(Comparator.comparing(BizMockExam::getCreateTime,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        if (exams.isEmpty()) {
            return new Stats(subject, 0, 0.0, null, 0.0, List.of(), "数据不足",
                    List.of(), List.of(), List.of());
        }

        List<BizMockExam> scoredExams = exams.stream()
                .filter(exam -> exam.getScore() != null)
                .toList();
        List<Integer> scores = scoredExams.stream()
                .map(BizMockExam::getScore)
                .toList();
        double averageScore = roundTwoDecimals(scores.stream().mapToInt(Integer::intValue).average().orElse(0.0));
        Integer latestScore = scores.isEmpty() ? null : scores.get(scores.size() - 1);
        double passRate = scores.isEmpty()
                ? 0.0
                : roundTwoDecimals(scores.stream().filter(score -> score >= 90).count() * 100.0 / scores.size());

        Integer highestScore = scores.isEmpty() ? null
                : scores.stream().mapToInt(Integer::intValue).max().getAsInt();
        Integer lowestScore = scores.isEmpty() ? null
                : scores.stream().mapToInt(Integer::intValue).min().getAsInt();
        int recentPassStreak = computeRecentPassStreak(scores);
        Integer averageSecondsPerQuestion = computeAverageSecondsPerQuestion(exams);
        Integer fullExamAverageDurationSec = computeFullExamAverageDurationSec(exams);

        Map<Long, Integer> wrongFrequency = new LinkedHashMap<>();
        for (BizMockExam exam : exams) {
            collectWrongQuestionIds(exam.getDetailJson()).forEach(id ->
                    wrongFrequency.merge(id, 1, Integer::sum));
        }
        List<Long> wrongIds = wrongFrequency.entrySet().stream()
                .sorted(Map.Entry.<Long, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(MAX_WRONG_QUESTION_IDS)
                .map(Map.Entry::getKey)
                .toList();
        Map<Long, BizQuestion> questions = questionQueryService.mapByIds(wrongIds);
        List<String> weakChapters = questions.values().stream()
                .filter(Objects::nonNull)
                .map(BizQuestion::getChapter)
                .map(com.jiakao.ydt.agent.role.facts.ChapterNameNormalizer::normalize)
                .filter(this::hasText)
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()))
                .entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey)
                .limit(8)
                .toList();
        List<String> weakTypes = questions.values().stream()
                .filter(Objects::nonNull)
                .map(BizQuestion::getQType)
                .filter(Objects::nonNull)
                .collect(Collectors.groupingBy(this::questionTypeLabel, Collectors.counting()))
                .entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey)
                .limit(5)
                .toList();

        int from = Math.max(0, scores.size() - MAX_RECENT_SCORES);
        int fromPoints = Math.max(0, scoredExams.size() - MAX_RECENT_SCORES);
        List<ExamPoint> recentExamPoints = scoredExams.subList(fromPoints, scoredExams.size()).stream()
                .map(exam -> new ExamPoint(
                        exam.getCreateTime() == null ? null : exam.getCreateTime().toLocalDate(),
                        exam.getScore(),
                        exam.getTotalCount(),
                        exam.getDurationSec()))
                .toList();
        return new Stats(subject, exams.size(), averageScore, latestScore, passRate,
                scores.subList(from, scores.size()), trend(scores), wrongIds, weakChapters, weakTypes,
                averageSecondsPerQuestion, fullExamAverageDurationSec, highestScore, lowestScore,
                recentPassStreak, recentExamPoints);
    }

    private int computeRecentPassStreak(List<Integer> scores) {
        int streak = 0;
        for (int i = scores.size() - 1; i >= 0; i--) {
            if (scores.get(i) >= 90) {
                streak++;
            } else {
                break;
            }
        }
        return streak;
    }

    private Integer computeAverageSecondsPerQuestion(List<BizMockExam> exams) {
        long sumDurationSec = 0L;
        long sumTotalCount = 0L;
        for (BizMockExam exam : exams) {
            Integer durationSec = exam.getDurationSec();
            Integer totalCount = exam.getTotalCount();
            if (durationSec != null && durationSec > 0 && totalCount != null && totalCount > 0) {
                sumDurationSec += durationSec;
                sumTotalCount += totalCount;
            }
        }
        if (sumTotalCount == 0L) {
            return null;
        }
        return Math.toIntExact(Math.round((double) sumDurationSec / sumTotalCount));
    }

    private Integer computeFullExamAverageDurationSec(List<BizMockExam> exams) {
        long sumDurationSec = 0L;
        int validCount = 0;
        for (BizMockExam exam : exams) {
            Integer durationSec = exam.getDurationSec();
            Integer totalCount = exam.getTotalCount();
            if (totalCount != null && totalCount >= 50 && durationSec != null && durationSec > 0) {
                sumDurationSec += durationSec;
                validCount++;
            }
        }
        if (validCount == 0) {
            return null;
        }
        return Math.toIntExact(Math.round((double) sumDurationSec / validCount));
    }

    private Integer requireSubject(DrivingAgentToolContext context) {
        Integer subject = context.request().subject();
        if (!SUPPORTED_SUBJECTS.contains(subject)) {
            throw new BusinessException("subject 只能是 1 或 4");
        }
        return subject;
    }

    private int boundedWindowDays(Integer requested) {
        int days = requested == null ? DEFAULT_WINDOW_DAYS : requested;
        if (days < 1 || days > 365) {
            throw new BusinessException("windowDays 必须在 1 到 365 之间");
        }
        return days;
    }

    private List<Long> collectWrongQuestionIds(String detailJson) {
        if (!hasText(detailJson)) {
            return List.of();
        }
        try {
            JsonNode rows = OBJECT_MAPPER.readTree(detailJson);
            if (!rows.isArray()) {
                return List.of();
            }
            List<Long> ids = new ArrayList<>();
            for (JsonNode row : rows) {
                if (row == null || !row.isObject()) {
                    continue;
                }
                Boolean correct = parseBooleanNode(row.get("correct"));
                if (correct == null) {
                    correct = parseBooleanNode(row.get("right"));
                }
                if (!Boolean.FALSE.equals(correct)) {
                    continue;
                }
                Long id = parseLongNode(row.get("question_id"));
                if (id == null) {
                    id = parseLongNode(row.get("questionId"));
                }
                if (id != null) {
                    ids.add(id);
                }
            }
            return ids;
        } catch (JsonProcessingException | RuntimeException ignored) {
            return List.of();
        }
    }

    private static Boolean parseBooleanNode(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isTextual()) {
            String text = node.asText().trim();
            if ("true".equalsIgnoreCase(text)) {
                return Boolean.TRUE;
            }
            if ("false".equalsIgnoreCase(text)) {
                return Boolean.FALSE;
            }
        }
        return null;
    }

    private static Long parseLongNode(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isNumber()) {
            return node.asLong();
        }
        if (node.isTextual()) {
            String text = node.asText().trim();
            if (!text.isEmpty()) {
                try {
                    return Long.parseLong(text);
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    private static double roundTwoDecimals(double value) {
        if (!Double.isFinite(value) || value == 0.0) {
            return 0.0;
        }
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private String trend(List<Integer> scores) {
        if (scores.size() < 2) {
            return "数据不足";
        }
        int delta = scores.get(scores.size() - 1) - scores.get(0);
        if (delta >= 5) {
            return "上升";
        }
        if (delta <= -5) {
            return "下降";
        }
        return "稳定";
    }

    private String questionTypeLabel(Integer qType) {
        return switch (qType) {
            case 1 -> "单选题";
            case 2 -> "判断题";
            case 3 -> "多选题";
            default -> "其他题型";
        };
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public record ExamPoint(
            LocalDate date,
            int score,
            Integer totalCount,
            Integer durationSec
    ) {
    }

    public record Stats(
            Integer subject,
            int examCount,
            double averageScore,
            Integer latestScore,
            double passRate,
            List<Integer> recentScores,
            String trend,
            List<Long> wrongQuestionIds,
            List<String> weakChapters,
            List<String> weakQuestionTypes,
            Integer averageSecondsPerQuestion,
            Integer fullExamAverageDurationSec,
            Integer highestScore,
            Integer lowestScore,
            int recentPassStreak,
            List<ExamPoint> recentExamPoints
    ) {
        public Stats {
            recentScores = List.copyOf(recentScores == null ? List.of() : recentScores);
            wrongQuestionIds = List.copyOf(wrongQuestionIds == null ? List.of() : wrongQuestionIds);
            weakChapters = List.copyOf(weakChapters == null ? List.of() : weakChapters);
            weakQuestionTypes = List.copyOf(weakQuestionTypes == null ? List.of() : weakQuestionTypes);
            recentExamPoints = List.copyOf(recentExamPoints == null ? List.of() : recentExamPoints);
        }

        /** 兼容构造器（Task 2 之前的所有调用方）：不包含做题节奏与分数极值/连过扩展字段。 */
        public Stats(
                Integer subject,
                int examCount,
                double averageScore,
                Integer latestScore,
                double passRate,
                List<Integer> recentScores,
                String trend,
                List<Long> wrongQuestionIds,
                List<String> weakChapters,
                List<String> weakQuestionTypes) {
            this(subject, examCount, averageScore, latestScore, passRate, recentScores, trend,
                    wrongQuestionIds, weakChapters, weakQuestionTypes,
                    null, null, null, null, 0, List.of());
        }

        public boolean hasHistory() {
            return examCount > 0;
        }
    }
}
