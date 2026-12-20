package com.jiakao.ydt.agent.tool;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.agent.role.facts.ChapterNameNormalizer;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizQuestionAction;
import com.jiakao.ydt.mapper.BizQuestionActionMapper;
import com.jiakao.ydt.service.QuestionQueryService;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Reads the current student's favorited and marked questions within the requested theory subject.
 * Identity is bound strictly to {@code context.userId()}.
 */
@Component
public class StudentQuestionActionTool implements DrivingAgentTool {

    public static final String NAME = "STUDENT_QUESTION_ACTIONS";
    private static final List<Integer> SUPPORTED_SUBJECTS = List.of(1, 4);
    private static final int MAX_CHAPTER_ENTRIES = 8;

    private final BizQuestionActionMapper questionActionMapper;
    private final QuestionQueryService questionQueryService;

    public StudentQuestionActionTool(BizQuestionActionMapper questionActionMapper,
                                     QuestionQueryService questionQueryService) {
        this.questionActionMapper = questionActionMapper;
        this.questionQueryService = questionQueryService;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Result execute(DrivingAgentToolContext context) {
        if (context == null || context.user() == null
                || !Roles.STUDENT.equalsIgnoreCase(context.user().getRoleCode())) {
            throw new BusinessException(403, "STUDENT_QUESTION_ACTIONS Tool 仅学员可用");
        }
        Integer subject = requireSubject(context);
        Long userId = context.userId();

        LambdaQueryWrapper<BizQuestionAction> query = new LambdaQueryWrapper<BizQuestionAction>()
                .eq(BizQuestionAction::getUserId, userId)
                .and(w -> w.eq(BizQuestionAction::getFavorite, true)
                        .or()
                        .eq(BizQuestionAction::getMarked, true));
        List<BizQuestionAction> rawRows = questionActionMapper.selectList(query);
        List<BizQuestionAction> rows = (rawRows == null ? List.<BizQuestionAction>of() : rawRows).stream()
                .filter(Objects::nonNull)
                .filter(row -> Objects.equals(row.getUserId(), userId))
                .filter(row -> row.getQuestionId() != null)
                .filter(row -> Boolean.TRUE.equals(row.getFavorite()) || Boolean.TRUE.equals(row.getMarked()))
                .toList();

        if (rows.isEmpty()) {
            return new Result(subject, 0, 0, Map.of(), Map.of());
        }

        List<Long> questionIds = rows.stream()
                .map(BizQuestionAction::getQuestionId)
                .distinct()
                .toList();
        Map<Long, BizQuestion> questions = questionQueryService.mapByIds(questionIds);
        if (questions == null || questions.isEmpty()) {
            return new Result(subject, 0, 0, Map.of(), Map.of());
        }

        int favoriteCount = 0;
        int markedCount = 0;
        Map<String, Integer> markedChapters = new LinkedHashMap<>();
        Map<String, Integer> favoriteChapters = new LinkedHashMap<>();

        for (BizQuestionAction row : rows) {
            BizQuestion question = QuestionQueryService.questionById(questions, row.getQuestionId());
            if (question == null || !Objects.equals(question.getSubject(), subject)) {
                continue;
            }
            String normalizedChapter = ChapterNameNormalizer.normalize(question.getChapter());
            boolean hasChapter = normalizedChapter != null && !normalizedChapter.isBlank();
            if (Boolean.TRUE.equals(row.getFavorite())) {
                favoriteCount++;
                if (hasChapter) {
                    favoriteChapters.merge(normalizedChapter, 1, Integer::sum);
                }
            }
            if (Boolean.TRUE.equals(row.getMarked())) {
                markedCount++;
                if (hasChapter) {
                    markedChapters.merge(normalizedChapter, 1, Integer::sum);
                }
            }
        }

        return new Result(subject, favoriteCount, markedCount,
                topChapters(markedChapters), topChapters(favoriteChapters));
    }

    private Integer requireSubject(DrivingAgentToolContext context) {
        Integer subject = context.request().subject();
        if (!SUPPORTED_SUBJECTS.contains(subject)) {
            throw new BusinessException("subject 只能是 1 或 4");
        }
        return subject;
    }

    private Map<String, Integer> topChapters(Map<String, Integer> raw) {
        if (raw.isEmpty()) {
            return Map.of();
        }
        return raw.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(MAX_CHAPTER_ENTRIES)
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                        (a, b) -> a, LinkedHashMap::new));
    }

    public record Result(
            int subject,
            int favoriteCount,
            int markedCount,
            Map<String, Integer> markedChapterCounts,
            Map<String, Integer> favoriteChapterCounts
    ) {
        public Result {
            markedChapterCounts = unmodifiableOrdered(markedChapterCounts);
            favoriteChapterCounts = unmodifiableOrdered(favoriteChapterCounts);
        }

        private static Map<String, Integer> unmodifiableOrdered(Map<String, Integer> source) {
            if (source == null || source.isEmpty()) {
                return Map.of();
            }
            return Collections.unmodifiableMap(new LinkedHashMap<>(source));
        }
    }
}
