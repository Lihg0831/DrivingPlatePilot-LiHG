package com.jiakao.ydt.agent.tool;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizWrongBook;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.service.QuestionQueryService;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Reads the current student's wrong-book rows and joins question metadata.
 */
@Component
public class WrongBookTool implements DrivingAgentTool {

    public static final String NAME = "WRONG_BOOK";
    private static final List<Integer> SUPPORTED_SUBJECTS = List.of(1, 4);
    /** 缺省窗口：与 {@code StudentAgentScopeResolver.DEFAULT_PERIOD_DAYS} 同值（数据长期不更新时取满上限）。 */
    private static final int DEFAULT_WINDOW_DAYS = 365;

    private final BizWrongBookMapper wrongBookMapper;
    private final QuestionQueryService questionQueryService;

    public WrongBookTool(BizWrongBookMapper wrongBookMapper, QuestionQueryService questionQueryService) {
        this.wrongBookMapper = wrongBookMapper;
        this.questionQueryService = questionQueryService;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Result execute(DrivingAgentToolContext context) {
        Integer subject = requireSubject(context);
        int windowDays = boundedWindowDays(context.request().windowDays());
        LocalDateTime cutoff = LocalDateTime.now().minusDays(windowDays);
        List<BizWrongBook> rows = wrongBookMapper.selectList(new LambdaQueryWrapper<BizWrongBook>()
                        .eq(BizWrongBook::getUserId, context.userId())
                        .orderByDesc(BizWrongBook::getWrongTimes)
                        .orderByDesc(BizWrongBook::getLastWrongAt))
                .stream()
                .filter(Objects::nonNull)
                .filter(row -> Objects.equals(row.getUserId(), context.userId()))
                .filter(row -> row.getLastWrongAt() == null || !row.getLastWrongAt().isBefore(cutoff))
                .toList();
        Map<Long, BizQuestion> questions = questionQueryService.mapByIds(rows.stream()
                .map(BizWrongBook::getQuestionId)
                .filter(Objects::nonNull)
                .distinct()
                .toList());

        List<Item> items = rows.stream()
                .map(row -> toItem(row, QuestionQueryService.questionById(questions, row.getQuestionId()), subject))
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(Item::wrongTimes).reversed()
                        .thenComparing(Item::lastWrongAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(100)
                .toList();
        Map<String, Integer> chapterCounts = items.stream()
                .map(Item::chapter)
                .map(com.jiakao.ydt.agent.role.facts.ChapterNameNormalizer::normalize)
                .filter(this::hasText)
                .collect(Collectors.groupingBy(Function.identity(), Collectors.summingInt(item -> 1)))
                .entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                        (a, b) -> a, LinkedHashMap::new));
        Map<String, Integer> typeCounts = items.stream()
                .map(Item::qType)
                .filter(Objects::nonNull)
                .map(this::questionTypeLabel)
                .collect(Collectors.groupingBy(Function.identity(), Collectors.summingInt(item -> 1)))
                .entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                        (a, b) -> a, LinkedHashMap::new));
        int totalWrongTimes = items.stream().mapToInt(Item::wrongTimes).sum();
        int stubbornQuestionCount = (int) items.stream()
                .filter(item -> item.wrongTimes() >= 2)
                .count();
        Map<String, Integer> stubbornChapterCounts = items.stream()
                .filter(item -> item.wrongTimes() >= 2)
                .map(Item::chapter)
                .map(com.jiakao.ydt.agent.role.facts.ChapterNameNormalizer::normalize)
                .filter(this::hasText)
                .collect(Collectors.groupingBy(Function.identity(), Collectors.summingInt(item -> 1)))
                .entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                        (a, b) -> a, LinkedHashMap::new));
        LocalDateTime latestWrongAt = items.stream()
                .map(Item::lastWrongAt)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(null);
        return new Result(subject, items.size(), totalWrongTimes, items, chapterCounts, typeCounts,
                stubbornQuestionCount, stubbornChapterCounts, latestWrongAt);
    }

    private Item toItem(BizWrongBook row, BizQuestion question, Integer requestedSubject) {
        if (question == null || !Objects.equals(question.getSubject(), requestedSubject)) {
            return null;
        }
        return new Item(row.getQuestionId(), question.getTitle(),
                com.jiakao.ydt.agent.role.facts.ChapterNameNormalizer.normalize(question.getChapter()),
                question.getQType(),
                row.getWrongTimes() == null ? 0 : row.getWrongTimes(), row.getLastWrongAt());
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

    public record Result(
            Integer subject,
            int questionCount,
            int totalWrongTimes,
            List<Item> items,
            Map<String, Integer> chapterCounts,
            Map<String, Integer> typeCounts,
            int stubbornQuestionCount,
            Map<String, Integer> stubbornChapterCounts,
            LocalDateTime latestWrongAt
    ) {
        public Result {
            items = List.copyOf(items == null ? List.of() : items);
            chapterCounts = chapterCounts == null || chapterCounts.isEmpty()
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(chapterCounts));
            typeCounts = typeCounts == null || typeCounts.isEmpty()
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(typeCounts));
            stubbornChapterCounts = stubbornChapterCounts == null || stubbornChapterCounts.isEmpty()
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(stubbornChapterCounts));
        }

        /** 兼容构造器（Task 2 之前的所有调用方）：不包含顽固错题与最近错题时间扩展字段。 */
        public Result(
                Integer subject,
                int questionCount,
                int totalWrongTimes,
                List<Item> items,
                Map<String, Integer> chapterCounts,
                Map<String, Integer> typeCounts) {
            this(subject, questionCount, totalWrongTimes, items, chapterCounts, typeCounts,
                    0, Map.of(), null);
        }
    }

    public record Item(
            Long questionId,
            String title,
            String chapter,
            Integer qType,
            int wrongTimes,
            LocalDateTime lastWrongAt
    ) {
    }
}
