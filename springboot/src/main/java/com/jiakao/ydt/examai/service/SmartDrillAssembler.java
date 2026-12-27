package com.jiakao.ydt.examai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.agent.role.facts.ChapterNameNormalizer;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.MockStartRequest;
import com.jiakao.ydt.dto.QuestionExamVO;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizQuestionAction;
import com.jiakao.ydt.entity.BizWrongBook;
import com.jiakao.ydt.examai.config.ExamAiProperties;
import com.jiakao.ydt.examai.dto.SmartDrillPlanVO;
import com.jiakao.ydt.mapper.BizQuestionActionMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 0-LLM deterministic {@code SMART_DRILL} question assembler.
 *
 * <ul>
 *   <li>Scenario A ({@code seedQuestionIds} supplied): 60% similar variants + 40% seed retries + chapter backfill.</li>
 *   <li>Scenario B (student profile/chapter drill): 40% forgetting-weighted wrong-book + 40% non-wrong-book
 *       similar variants + 20% marked/favorite &amp; top weak-chapter reinforcement (or balanced cold-start).</li>
 * </ul>
 */
@Service
public class SmartDrillAssembler {

    public static final int DEFAULT_SMART_DRILL_COUNT = 15;
    public static final int MAX_SMART_DRILL_COUNT = 50;
    public static final int MAX_SEED_QUESTIONS = 20;

    private final BizWrongBookMapper wrongBookMapper;
    @Nullable
    private final BizQuestionActionMapper actionMapper;
    private final QuestionSimilarityService similarityService;
    private final ExamAiProperties examAiProperties;
    private final Clock clock;

    @Autowired
    public SmartDrillAssembler(
            BizWrongBookMapper wrongBookMapper,
            ObjectProvider<BizQuestionActionMapper> actionMapperProvider,
            QuestionSimilarityService similarityService,
            ExamAiProperties examAiProperties) {
        this(
                wrongBookMapper,
                actionMapperProvider == null ? null : actionMapperProvider.getIfAvailable(),
                similarityService,
                examAiProperties,
                Clock.systemDefaultZone());
    }

    public SmartDrillAssembler(
            BizWrongBookMapper wrongBookMapper,
            @Nullable BizQuestionActionMapper actionMapper,
            QuestionSimilarityService similarityService,
            ExamAiProperties examAiProperties,
            Clock clock) {
        this.wrongBookMapper = Objects.requireNonNull(wrongBookMapper, "wrongBookMapper");
        this.actionMapper = actionMapper;
        this.similarityService = Objects.requireNonNull(similarityService, "similarityService");
        this.examAiProperties = Objects.requireNonNull(examAiProperties, "examAiProperties");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public SmartDrillSelection assemble(
            @Nullable Long userId,
            MockStartRequest req,
            List<BizQuestion> subjectPool,
            boolean allowVector) {
        if (subjectPool == null || subjectPool.isEmpty()) {
            throw new BusinessException(400, "EXAM_QUESTION_POOL_EMPTY: 当前科目暂无可用题目");
        }
        int requested = req.getQuestionCount() == null ? DEFAULT_SMART_DRILL_COUNT : req.getQuestionCount();
        int targetCount = Math.min(subjectPool.size(), Math.max(1, Math.min(MAX_SMART_DRILL_COUNT, requested)));

        Map<Long, BizQuestion> poolById = new LinkedHashMap<>();
        for (BizQuestion q : subjectPool) {
            if (q != null && q.getId() != null) {
                poolById.putIfAbsent(q.getId(), q);
            }
        }

        List<BizQuestion> validSeeds = resolveValidSeeds(req.getSeedQuestionIds(), poolById);
        if (req.getSeedQuestionIds() != null && !req.getSeedQuestionIds().isEmpty()) {
            if (!validSeeds.isEmpty()) {
                return assembleSeedMode(req.getSubject(), validSeeds, subjectPool, targetCount, allowVector);
            }
            if (userId == null) {
                throw new BusinessException(400, "EXAM_FORBIDDEN: 游客变体巩固必须提供当前科目的有效错题编号");
            }
        }

        if (userId == null) {
            throw new BusinessException(400, "EXAM_FORBIDDEN: 游客模式仅支持基于本场错题的变体巩固");
        }

        return assembleStudentProfileMode(userId, req, subjectPool, poolById, targetCount, allowVector);
    }

    private SmartDrillSelection assembleSeedMode(
            Integer subject,
            List<BizQuestion> validSeeds,
            List<BizQuestion> subjectPool,
            int targetCount,
            boolean allowVector) {
        Set<Long> seedIds = new LinkedHashSet<>();
        Set<String> seedChapters = new LinkedHashSet<>();
        for (BizQuestion seed : validSeeds) {
            seedIds.add(seed.getId());
            String ch = normalizeChapter(seed.getChapter());
            if (ch != null) {
                seedChapters.add(ch);
            }
        }

        int similarTarget = targetCount <= 1 ? 0 : (int) Math.round(targetCount * 0.60);
        int retryTarget = Math.min(validSeeds.size(), Math.max(1, targetCount - similarTarget));
        similarTarget = Math.min(similarTarget, Math.max(0, targetCount - retryTarget));

        List<QuestionSimilarityService.SimilarMatch> similarMatches = similarTarget > 0
                ? similarityService.findSimilar(
                        subject,
                        validSeeds,
                        seedIds,
                        similarTarget,
                        allowVector,
                        examAiProperties.boundedSimilarVectorTimeoutMs(),
                        subjectPool)
                : List.of();

        boolean vectorUsed = similarMatches.stream()
                .anyMatch(m -> QuestionSimilarityService.SOURCE_VECTOR.equals(m.matchSource()));

        Set<Long> usedIds = new LinkedHashSet<>();
        List<QuestionExamVO> similarBucket = new ArrayList<>();
        for (QuestionSimilarityService.SimilarMatch m : similarMatches) {
            if (usedIds.add(m.question().getId())) {
                String reason = QuestionSimilarityService.SOURCE_VECTOR.equals(m.matchSource())
                        ? "AI 语义匹配同类变体"
                        : "同章节同类考点变体";
                similarBucket.add(toTaggedVo(m.question(), "相似变体", reason));
            }
        }

        List<QuestionExamVO> retryBucket = new ArrayList<>();
        for (BizQuestion seed : validSeeds) {
            if (retryBucket.size() >= retryTarget) {
                break;
            }
            if (usedIds.add(seed.getId())) {
                retryBucket.add(toTaggedVo(seed, "失分重练", "原题复测巩固薄弱点"));
            }
        }

        List<QuestionExamVO> backfillBucket = new ArrayList<>();
        int remaining = targetCount - (similarBucket.size() + retryBucket.size());
        if (remaining > 0) {
            for (BizQuestion q : subjectPool) {
                if (backfillBucket.size() >= remaining) {
                    break;
                }
                if (q.getId() != null && !usedIds.contains(q.getId()) && seedChapters.contains(normalizeChapter(q.getChapter()))) {
                    usedIds.add(q.getId());
                    backfillBucket.add(toTaggedVo(q, "章节巩固", "聚焦失分章节强化练习"));
                }
            }
            for (BizQuestion q : subjectPool) {
                if (backfillBucket.size() >= remaining) {
                    break;
                }
                if (q.getId() != null && usedIds.add(q.getId())) {
                    backfillBucket.add(toTaggedVo(q, "章节巩固", "同科目考点补充巩固"));
                }
            }
        }

        List<QuestionExamVO> interleaved = interleave(similarBucket, retryBucket, backfillBucket);
        List<String> focusChapters = seedChapters.stream().limit(3).toList();
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("similarVariants", similarBucket.size());
        counts.put("seedRetry", retryBucket.size());
        if (!backfillBucket.isEmpty()) {
            counts.put("chapterReinforce", backfillBucket.size());
        }
        StringBuilder labelBuilder = new StringBuilder();
        labelBuilder.append("针对 ").append(validSeeds.size()).append(" 道重点题举一反三巩固（相似变体 ")
                .append(similarBucket.size()).append(" 题 · 原题复测 ")
                .append(retryBucket.size()).append(" 题");
        if (!backfillBucket.isEmpty()) {
            labelBuilder.append(" · 章节巩固 ").append(backfillBucket.size()).append(" 题");
        }
        labelBuilder.append("）");
        String label = labelBuilder.toString();

        return new SmartDrillSelection(
                interleaved,
                new SmartDrillPlanVO(label, focusChapters, vectorUsed, counts));
    }

    private SmartDrillSelection assembleStudentProfileMode(
            Long userId,
            MockStartRequest req,
            List<BizQuestion> subjectPool,
            Map<Long, BizQuestion> poolById,
            int targetCount,
            boolean allowVector) {
        String requestedChapter = normalizeChapter(req.getChapter());

        List<BizWrongBook> rawWrongs = safeLoadWrongs(userId);
        List<BizQuestionAction> rawActions = safeLoadActions(userId);

        LocalDateTime now = LocalDateTime.now(clock);
        List<WeightedWrong> subjectWrongs = new ArrayList<>();
        Set<Long> allWrongIds = new HashSet<>();
        Map<String, Integer> chapterWrongCounts = new HashMap<>();

        for (BizWrongBook wb : rawWrongs) {
            if (wb == null || wb.getQuestionId() == null) {
                continue;
            }
            BizQuestion q = poolById.get(wb.getQuestionId());
            if (q == null) {
                continue;
            }
            allWrongIds.add(q.getId());
            int wrongTimes = wb.getWrongTimes() == null ? 1 : Math.max(1, wb.getWrongTimes());
            long daysSince = wb.getLastWrongAt() == null
                    ? 0L
                    : Math.max(0L, ChronoUnit.DAYS.between(wb.getLastWrongAt(), now));
            double weight = Math.min(wrongTimes, 10) * 3.0 + Math.min(daysSince, 30L) * 0.4;
            String ch = normalizeChapter(q.getChapter());
            boolean matchesRequested = requestedChapter != null && requestedChapter.equals(ch);
            if (ch != null) {
                chapterWrongCounts.merge(ch, wrongTimes, Integer::sum);
            }
            subjectWrongs.add(new WeightedWrong(q, wrongTimes, daysSince, weight, matchesRequested));
        }

        if (subjectWrongs.isEmpty()) {
            return assembleColdStart(requestedChapter, subjectPool, targetCount);
        }

        subjectWrongs.sort(Comparator
                .comparing((WeightedWrong w) -> w.matchesRequestedChapter() ? 0 : 1)
                .thenComparing(Comparator.comparingDouble(WeightedWrong::weight).reversed())
                .thenComparing(w -> w.question().getId()));

        int bucket1Target = Math.max(1, (int) Math.round(targetCount * 0.40));
        int bucket2Target = Math.max(1, (int) Math.round(targetCount * 0.40));
        int bucket3Target = Math.max(0, targetCount - bucket1Target - bucket2Target);

        Set<Long> usedIds = new LinkedHashSet<>();

        // Bucket 1: 40% stubborn / forgotten wrong questions
        List<QuestionExamVO> bucket1 = new ArrayList<>();
        List<BizQuestion> bucket1Questions = new ArrayList<>();
        for (WeightedWrong ww : subjectWrongs) {
            if (bucket1.size() >= bucket1Target) {
                break;
            }
            if (usedIds.add(ww.question().getId())) {
                String tag = ww.wrongTimes() >= 2 ? "高频错题" : "错题回顾";
                String reason = "曾错 " + ww.wrongTimes() + " 次 · 距上次 " + ww.daysSince() + " 天";
                bucket1.add(toTaggedVo(ww.question(), tag, reason));
                bucket1Questions.add(ww.question());
            }
        }

        // Bucket 2: 40% non-wrong-book similar variants from Bucket 1 Top-5 seeds
        List<BizQuestion> variantSeeds = bucket1Questions.size() <= 5
                ? bucket1Questions
                : bucket1Questions.subList(0, 5);
        Set<Long> excludeForVariants = new HashSet<>(allWrongIds);
        excludeForVariants.addAll(usedIds);

        List<QuestionSimilarityService.SimilarMatch> similarMatches = bucket2Target > 0
                ? similarityService.findSimilar(
                        req.getSubject(),
                        variantSeeds,
                        excludeForVariants,
                        bucket2Target,
                        allowVector,
                        examAiProperties.boundedSimilarVectorTimeoutMs(),
                        subjectPool)
                : List.of();
        boolean vectorUsed = similarMatches.stream()
                .anyMatch(m -> QuestionSimilarityService.SOURCE_VECTOR.equals(m.matchSource()));

        List<QuestionExamVO> bucket2 = new ArrayList<>();
        for (QuestionSimilarityService.SimilarMatch m : similarMatches) {
            if (usedIds.add(m.question().getId())) {
                String reason = QuestionSimilarityService.SOURCE_VECTOR.equals(m.matchSource())
                        ? "关联薄弱点 AI 语义举一反三"
                        : "关联薄弱点举一反三";
                bucket2.add(toTaggedVo(m.question(), "相似变体", reason));
            }
        }

        // Bucket 3: remaining slots (20% + any shortfall from B1/B2) -> marked/favorite + top-2 weak chapters
        int remainingNeeded = Math.max(bucket3Target, targetCount - (bucket1.size() + bucket2.size()));
        List<QuestionExamVO> bucket3 = new ArrayList<>();

        // 3a. Marked / favorite questions
        List<BizQuestionAction> prioritizedActions = rawActions.stream()
                .filter(Objects::nonNull)
                .filter(a -> a.getQuestionId() != null && poolById.containsKey(a.getQuestionId()))
                .filter(a -> Boolean.TRUE.equals(a.getMarked()) || Boolean.TRUE.equals(a.getFavorite()))
                .sorted(Comparator
                        .comparing((BizQuestionAction a) -> {
                            BizQuestion q = poolById.get(a.getQuestionId());
                            return requestedChapter != null && requestedChapter.equals(normalizeChapter(q.getChapter())) ? 0 : 1;
                        })
                        .thenComparing(a -> Boolean.TRUE.equals(a.getMarked()) ? 0 : 1)
                        .thenComparing(BizQuestionAction::getQuestionId))
                .toList();
        for (BizQuestionAction act : prioritizedActions) {
            if (bucket3.size() >= remainingNeeded) {
                break;
            }
            BizQuestion q = poolById.get(act.getQuestionId());
            if (q != null && usedIds.add(q.getId())) {
                String reason = Boolean.TRUE.equals(act.getMarked()) ? "你标记的重点题目" : "你收藏的重点题目";
                bucket3.add(toTaggedVo(q, "标记重点", reason));
            }
        }

        // 3b. Top-2 weak chapters (plus requestedChapter if specified) unpracticed first
        List<String> topWeakChapters = new ArrayList<>();
        if (requestedChapter != null) {
            topWeakChapters.add(requestedChapter);
        }
        chapterWrongCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey)
                .forEach(ch -> {
                    if (!topWeakChapters.contains(ch) && topWeakChapters.size() < 3) {
                        topWeakChapters.add(ch);
                    }
                });

        Set<String> targetWeakSet = new LinkedHashSet<>(
                topWeakChapters.size() <= 2 ? topWeakChapters : topWeakChapters.subList(0, 2));

        if (bucket3.size() < remainingNeeded && !targetWeakSet.isEmpty()) {
            // Prefer unpracticed (not in wrong book) questions in weak chapters first
            for (BizQuestion q : subjectPool) {
                if (bucket3.size() >= remainingNeeded) {
                    break;
                }
                String ch = normalizeChapter(q.getChapter());
                if (q.getId() != null && !usedIds.contains(q.getId()) && !allWrongIds.contains(q.getId())
                        && ch != null && targetWeakSet.contains(ch)) {
                    usedIds.add(q.getId());
                    bucket3.add(toTaggedVo(q, "薄弱章节", "强化薄弱章节「" + ch + "」"));
                }
            }
        }

        // 3c. Backfill any remaining shortfall from subjectPool
        if (bucket1.size() + bucket2.size() + bucket3.size() < targetCount) {
            for (BizQuestion q : subjectPool) {
                if (bucket1.size() + bucket2.size() + bucket3.size() >= targetCount) {
                    break;
                }
                if (q.getId() != null && usedIds.add(q.getId())) {
                    String ch = normalizeChapter(q.getChapter());
                    bucket3.add(toTaggedVo(q, "薄弱章节",
                            ch != null ? "强化「" + ch + "」综合考点" : "同科目高频考点补充"));
                }
            }
        }

        List<QuestionExamVO> interleaved = interleave(bucket1, bucket2, bucket3);
        List<String> focusChapters = topWeakChapters.stream().limit(3).toList();

        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("wrongReview", bucket1.size());
        counts.put("similarVariants", bucket2.size());
        counts.put("weakReinforce", bucket3.size());

        String label = "错题回顾 " + bucket1.size() + " 题 · 相似变体 " + bucket2.size()
                + " 题 · 重点强化 " + bucket3.size() + " 题";

        return new SmartDrillSelection(
                interleaved,
                new SmartDrillPlanVO(label, focusChapters, vectorUsed, counts));
    }

    private SmartDrillSelection assembleColdStart(
            @Nullable String requestedChapter,
            List<BizQuestion> subjectPool,
            int targetCount) {
        Map<String, List<BizQuestion>> byChapter = new LinkedHashMap<>();
        for (BizQuestion q : subjectPool) {
            if (q == null || q.getId() == null) {
                continue;
            }
            String ch = normalizeChapter(q.getChapter());
            String key = ch == null ? "综合考点" : ch;
            byChapter.computeIfAbsent(key, ignored -> new ArrayList<>()).add(q);
        }

        List<String> chapterOrder = new ArrayList<>(byChapter.keySet());
        chapterOrder.sort(Comparator
                .comparing((String ch) -> requestedChapter != null && requestedChapter.equals(ch) ? 0 : 1)
                .thenComparing(Comparator.comparingInt((String ch) -> byChapter.get(ch).size()).reversed())
                .thenComparing(Comparator.naturalOrder()));

        List<QuestionExamVO> selected = new ArrayList<>(targetCount);
        Set<Long> usedIds = new LinkedHashSet<>();

        // If a specific chapter is requested, prioritize it first
        if (requestedChapter != null && byChapter.containsKey(requestedChapter)) {
            for (BizQuestion q : byChapter.get(requestedChapter)) {
                if (selected.size() >= targetCount) {
                    break;
                }
                if (usedIds.add(q.getId())) {
                    selected.add(toTaggedVo(q, "摸底精选", "聚焦「" + requestedChapter + "」核心考点摸底"));
                }
            }
        }

        // Round-robin across chapters for balanced baseline coverage
        int round = 0;
        while (selected.size() < targetCount) {
            boolean progressed = false;
            for (String ch : chapterOrder) {
                if (selected.size() >= targetCount) {
                    break;
                }
                List<BizQuestion> list = byChapter.get(ch);
                if (round < list.size()) {
                    BizQuestion q = list.get(round);
                    if (usedIds.add(q.getId())) {
                        selected.add(toTaggedVo(q, "摸底精选", "高频核心章节「" + ch + "」摸底精选"));
                    }
                    progressed = true;
                }
            }
            if (!progressed) {
                break;
            }
            round++;
        }

        List<String> focusChapters = new ArrayList<>();
        if (requestedChapter != null) {
            focusChapters.add(requestedChapter);
        }
        for (String ch : chapterOrder) {
            if (!focusChapters.contains(ch) && focusChapters.size() < 3) {
                focusChapters.add(ch);
            }
        }

        return new SmartDrillSelection(
                selected,
                new SmartDrillPlanVO(
                        "核心高频章节均衡摸底特训（共 " + selected.size() + " 题）",
                        focusChapters,
                        false,
                        Map.of("coldStart", selected.size())));
    }

    private List<BizQuestion> resolveValidSeeds(List<Long> seedIds, Map<Long, BizQuestion> poolById) {
        if (seedIds == null || seedIds.isEmpty()) {
            return List.of();
        }
        List<BizQuestion> seeds = new ArrayList<>();
        Set<Long> seen = new LinkedHashSet<>();
        for (Long id : seedIds) {
            if (id == null || !seen.add(id)) {
                continue;
            }
            BizQuestion q = poolById.get(id);
            if (q != null) {
                seeds.add(q);
                if (seeds.size() >= MAX_SEED_QUESTIONS) {
                    break;
                }
            }
        }
        return seeds;
    }

    private List<BizWrongBook> safeLoadWrongs(Long userId) {
        List<BizWrongBook> list = wrongBookMapper.selectList(new LambdaQueryWrapper<BizWrongBook>()
                .eq(BizWrongBook::getUserId, userId));
        return list == null ? List.of() : list;
    }

    private List<BizQuestionAction> safeLoadActions(Long userId) {
        if (actionMapper == null) {
            return List.of();
        }
        List<BizQuestionAction> list = actionMapper.selectList(new LambdaQueryWrapper<BizQuestionAction>()
                .eq(BizQuestionAction::getUserId, userId));
        return list == null ? List.of() : list;
    }

    private static List<QuestionExamVO> interleave(
            List<QuestionExamVO> b1, List<QuestionExamVO> b2, List<QuestionExamVO> b3) {
        int total = b1.size() + b2.size() + b3.size();
        List<QuestionExamVO> result = new ArrayList<>(total);
        int i1 = 0, i2 = 0, i3 = 0;
        while (result.size() < total) {
            if (i1 < b1.size()) {
                result.add(b1.get(i1++));
            }
            if (i2 < b2.size()) {
                result.add(b2.get(i2++));
            }
            if (i3 < b3.size()) {
                result.add(b3.get(i3++));
            }
        }
        return result;
    }

    private static QuestionExamVO toTaggedVo(BizQuestion q, String drillTag, String drillReason) {
        QuestionExamVO vo = new QuestionExamVO();
        BeanUtils.copyProperties(q, vo);
        vo.setDrillTag(drillTag);
        vo.setDrillReason(drillReason);
        return vo;
    }

    private static String normalizeChapter(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = ChapterNameNormalizer.normalize(raw);
        return normalized != null ? normalized : raw.trim();
    }

    private record WeightedWrong(
            BizQuestion question,
            int wrongTimes,
            long daysSince,
            double weight,
            boolean matchesRequestedChapter
    ) {
    }

    public record SmartDrillSelection(
            List<QuestionExamVO> items,
            SmartDrillPlanVO plan
    ) {
    }
}
