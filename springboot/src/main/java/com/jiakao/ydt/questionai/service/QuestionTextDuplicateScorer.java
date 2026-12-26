package com.jiakao.ydt.questionai.service;

import com.jiakao.ydt.entity.BizQuestion;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯文本题干查重器与倒排索引批量查重引擎（#10A，0 外部网络 I/O）。
 *
 * <p>独立于 {@code chapter}/{@code qType}，保留交规数字/速度/记分/距离特征（如 {@code 120km/h}、{@code 6分}、{@code 30米}）：
 * 归一化题干精确匹配直接返回 {@code 1.0}，否则计算 CJK/数字/字母 Bigram + 数值特征 Jaccard；
 * 批量体检按 {@code subject} 分区、跳过停用词及 {@code DF > 60} 高频词项，并硬限最大 50,000 对 / 1500ms。</p>
 */
@Component
public class QuestionTextDuplicateScorer {

    public static final int DEFAULT_MAX_DF = 60;
    public static final int DEFAULT_MAX_EVALUATIONS = 50_000;
    public static final long DEFAULT_MAX_TIME_MS = 1_500L;
    private static final int MIN_EXACT_TITLE_LENGTH = 6;

    private static final Pattern NUMBER_UNIT_PATTERN =
            Pattern.compile("[0-9]+(?:[a-z]{1,4}|[\\u4e00-\\u9fff]{1,2})?");

    private static final Set<String> STOP_BIGRAMS = Set.of(
            "机动", "动车", "驾驶", "驶人", "以下", "说法", "正确", "错误", "行为",
            "什么", "哪种", "下列", "关于", "应当", "可以", "不得", "的是", "图中",
            "图示", "这种", "情况", "时候", "应该", "需要", "如何", "道路", "交通",
            "车辆", "行驶", "安全", "注意", "如下", "请问", "哪项"
    );

    /**
     * 题干归一化：全角字母/数字转半角、ASCII 转小写，仅保留汉字、数字与英文字母。
     */
    public String normalizeTitle(@Nullable String rawTitle) {
        if (rawTitle == null || rawTitle.isBlank()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(rawTitle.length());
        for (int i = 0; i < rawTitle.length(); i++) {
            char ch = rawTitle.charAt(i);
            if (ch >= '\uFF10' && ch <= '\uFF19') {
                ch = (char) (ch - '\uFF10' + '0');
            } else if (ch >= '\uFF21' && ch <= '\uFF3A') {
                ch = (char) (ch - '\uFF21' + 'a');
            } else if (ch >= '\uFF41' && ch <= '\uFF5A') {
                ch = (char) (ch - '\uFF41' + 'a');
            } else if (ch >= 'A' && ch <= 'Z') {
                ch = (char) (ch - 'A' + 'a');
            }
            if ((ch >= '\u4e00' && ch <= '\u9fff')
                    || (ch >= '0' && ch <= '9')
                    || (ch >= 'a' && ch <= 'z')) {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    /**
     * 提取 CJK/数字/字母 Bigram 及交规数值/单位特征集合。
     */
    public Set<String> extractFeatures(@Nullable String rawTitle) {
        String norm = normalizeTitle(rawTitle);
        if (norm.isEmpty()) {
            return Set.of();
        }
        Set<String> features = new LinkedHashSet<>();

        // 显式保留数字及紧邻单位（如 120km、120、6分、30米）
        Matcher m = NUMBER_UNIT_PATTERN.matcher(norm);
        while (m.find()) {
            String token = m.group();
            features.add("n:" + token);
            int digitEnd = 0;
            while (digitEnd < token.length() && Character.isDigit(token.charAt(digitEnd))) {
                digitEnd++;
            }
            if (digitEnd > 0 && digitEnd < token.length()) {
                features.add("n:" + token.substring(0, digitEnd));
            }
        }

        // 2-char Bigram（过滤高频通用停用 Bigram）
        if (norm.length() >= 2) {
            for (int i = 0; i < norm.length() - 1; i++) {
                String bg = norm.substring(i, i + 2);
                if (!STOP_BIGRAMS.contains(bg)) {
                    features.add(bg);
                }
            }
        }
        if (features.isEmpty()) {
            if (norm.length() >= 2) {
                for (int i = 0; i < norm.length() - 1; i++) {
                    features.add(norm.substring(i, i + 2));
                }
            } else {
                features.add(norm);
            }
        }
        return features;
    }

    /**
     * 计算两道题题干纯文本相似度（归一化精确一致为 1.0，否则返回特征 Jaccard）。
     */
    public double score(@Nullable String titleA, @Nullable String titleB) {
        String normA = normalizeTitle(titleA);
        String normB = normalizeTitle(titleB);
        if (normA.isEmpty() || normB.isEmpty()) {
            return 0.0;
        }
        if (normA.equals(normB)) {
            return 1.0;
        }
        return jaccard(extractFeatures(titleA), extractFeatures(titleB));
    }

    /**
     * 单题编辑/新增时的纯文本相似题扫描（用于与向量查重双引擎合并）。
     */
    public List<TextDuplicateHit> findTopDuplicates(
            @Nullable Integer subject,
            String rawTitle,
            @Nullable Long excludeId,
            List<BizQuestion> pool,
            double minScore,
            int limit) {
        if (rawTitle == null || rawTitle.isBlank() || pool == null || pool.isEmpty() || limit <= 0) {
            return List.of();
        }
        String seedNorm = normalizeTitle(rawTitle);
        if (seedNorm.isEmpty()) {
            return List.of();
        }
        Set<String> seedFeatures = extractFeatures(rawTitle);
        List<TextDuplicateHit> hits = new ArrayList<>();
        for (BizQuestion cand : pool) {
            if (cand == null || cand.getId() == null) {
                continue;
            }
            if (excludeId != null && Objects.equals(excludeId, cand.getId())) {
                continue;
            }
            if (subject != null && !Objects.equals(subject, cand.getSubject())) {
                continue;
            }
            String candNorm = normalizeTitle(cand.getTitle());
            if (candNorm.isEmpty()) {
                continue;
            }
            double sim;
            boolean exact;
            if (seedNorm.equals(candNorm)) {
                sim = 1.0;
                exact = true;
            } else {
                sim = jaccard(seedFeatures, extractFeatures(cand.getTitle()));
                exact = false;
            }
            if (sim >= minScore) {
                hits.add(new TextDuplicateHit(cand, round2(sim), exact));
            }
        }
        hits.sort(Comparator.comparingDouble(TextDuplicateHit::similarity).reversed()
                .thenComparing(h -> h.question().getId()));
        return hits.size() <= limit ? List.copyOf(hits) : List.copyOf(hits.subList(0, limit));
    }

    /**
     * 题库体检倒排索引查重：按科目分区、先 O(N) 精确哈希分桶，再倒排跳过 {@code DF > 60}，
     * 仅评估共享 {@code >= 2} 词项的候选对，硬限最大评估对数与耗时。
     */
    public List<AuditDuplicatePair> findDuplicatePairsForAudit(
            List<BizQuestion> questions,
            double minBigramScore,
            int maxPairs,
            int maxEvaluations,
            long maxTimeMs) {
        if (questions == null || questions.size() < 2 || maxPairs <= 0) {
            return List.of();
        }
        int effectiveMaxEval = Math.max(100, maxEvaluations);
        long deadlineNanos = System.nanoTime() + Math.max(50L, maxTimeMs) * 1_000_000L;

        // 按 subject 分区，避免跨科目误判
        Map<Integer, List<BizQuestion>> bySubject = new LinkedHashMap<>();
        for (BizQuestion q : questions) {
            if (q == null || q.getId() == null || q.getTitle() == null || q.getTitle().isBlank()) {
                continue;
            }
            int subj = q.getSubject() == null ? 0 : q.getSubject();
            bySubject.computeIfAbsent(subj, k -> new ArrayList<>()).add(q);
        }

        List<AuditDuplicatePair> found = new ArrayList<>();
        Set<PairKey> seenPairKeys = new HashSet<>();
        int evaluated = 0;

        for (List<BizQuestion> bucket : bySubject.values()) {
            if (System.nanoTime() >= deadlineNanos || evaluated >= effectiveMaxEval) {
                break;
            }
            if (bucket.size() < 2) {
                continue;
            }
            int n = bucket.size();
            String[] norms = new String[n];
            @SuppressWarnings("unchecked")
            Set<String>[] featureSets = new Set[n];

            // Pass 1: O(N) exact normalized title bucketing
            Map<String, List<Integer>> exactGroups = new HashMap<>();
            for (int i = 0; i < n; i++) {
                String norm = normalizeTitle(bucket.get(i).getTitle());
                norms[i] = norm;
                if (norm.length() >= MIN_EXACT_TITLE_LENGTH) {
                    exactGroups.computeIfAbsent(norm, k -> new ArrayList<>()).add(i);
                }
            }
            for (List<Integer> group : exactGroups.values()) {
                if (group.size() < 2) {
                    continue;
                }
                for (int a = 0; a < group.size() && evaluated < effectiveMaxEval; a++) {
                    for (int b = a + 1; b < group.size() && evaluated < effectiveMaxEval; b++) {
                        BizQuestion qa = bucket.get(group.get(a));
                        BizQuestion qb = bucket.get(group.get(b));
                        PairKey key = PairKey.of(qa.getId(), qb.getId());
                        if (seenPairKeys.add(key)) {
                            evaluated++;
                            found.add(orderedPair(qa, qb, 1.0, "EXACT"));
                        }
                    }
                }
            }

            if (System.nanoTime() >= deadlineNanos || evaluated >= effectiveMaxEval) {
                break;
            }

            // Pass 2: Inverted index over CJK + numeric/alpha bigrams (skip DF > 60)
            Map<String, List<Integer>> postings = new HashMap<>();
            for (int i = 0; i < n; i++) {
                Set<String> feats = extractFeatures(bucket.get(i).getTitle());
                featureSets[i] = feats;
                for (String f : feats) {
                    postings.computeIfAbsent(f, k -> new ArrayList<>()).add(i);
                }
            }

            Map<Long, Integer> sharedCounts = new HashMap<>();
            for (List<Integer> docIds : postings.values()) {
                int df = docIds.size();
                if (df < 2 || df > DEFAULT_MAX_DF) {
                    continue;
                }
                for (int a = 0; a < df; a++) {
                    int idxA = docIds.get(a);
                    for (int b = a + 1; b < df; b++) {
                        int idxB = docIds.get(b);
                        long idxKey = (((long) idxA) << 32) | (idxB & 0xFFFFFFFFL);
                        sharedCounts.merge(idxKey, 1, Integer::sum);
                    }
                    if (sharedCounts.size() > effectiveMaxEval * 4) {
                        break;
                    }
                }
                if (System.nanoTime() >= deadlineNanos || sharedCounts.size() > effectiveMaxEval * 4) {
                    break;
                }
            }

            for (Map.Entry<Long, Integer> entry : sharedCounts.entrySet()) {
                if (evaluated >= effectiveMaxEval || System.nanoTime() >= deadlineNanos) {
                    break;
                }
                if (entry.getValue() < 2) {
                    continue;
                }
                long idxKey = entry.getKey();
                int idxA = (int) (idxKey >>> 32);
                int idxB = (int) idxKey;
                BizQuestion qa = bucket.get(idxA);
                BizQuestion qb = bucket.get(idxB);
                PairKey pKey = PairKey.of(qa.getId(), qb.getId());
                if (!seenPairKeys.add(pKey)) {
                    continue;
                }
                evaluated++;
                double sim = jaccard(featureSets[idxA], featureSets[idxB]);
                if (sim >= minBigramScore) {
                    found.add(orderedPair(qa, qb, round2(sim), "BIGRAM"));
                }
            }
        }

        found.sort(Comparator.comparingDouble(AuditDuplicatePair::similarity).reversed()
                .thenComparing(p -> p.questionA().getId())
                .thenComparing(p -> p.questionB().getId()));
        return found.size() <= maxPairs ? List.copyOf(found) : List.copyOf(found.subList(0, maxPairs));
    }

    private static double jaccard(Set<String> a, Set<String> b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) {
            return 0.0;
        }
        Set<String> smaller = a.size() <= b.size() ? a : b;
        Set<String> larger = smaller == a ? b : a;
        int inter = 0;
        for (String item : smaller) {
            if (larger.contains(item)) {
                inter++;
            }
        }
        if (inter == 0) {
            return 0.0;
        }
        int union = a.size() + b.size() - inter;
        return union <= 0 ? 0.0 : (double) inter / union;
    }

    private record PairKey(long minId, long maxId) {
        static PairKey of(long idA, long idB) {
            return idA <= idB ? new PairKey(idA, idB) : new PairKey(idB, idA);
        }
    }

    private static AuditDuplicatePair orderedPair(BizQuestion a, BizQuestion b, double sim, String matchType) {
        if (a.getId() <= b.getId()) {
            return new AuditDuplicatePair(a, b, sim, matchType);
        }
        return new AuditDuplicatePair(b, a, sim, matchType);
    }

    private static double round2(double val) {
        if (!Double.isFinite(val)) {
            return 0.0;
        }
        return BigDecimal.valueOf(val).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    public record TextDuplicateHit(BizQuestion question, double similarity, boolean exact) {
    }

    public record AuditDuplicatePair(BizQuestion questionA, BizQuestion questionB, double similarity, String matchType) {
    }
}
