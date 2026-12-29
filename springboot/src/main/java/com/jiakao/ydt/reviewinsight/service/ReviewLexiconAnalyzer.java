package com.jiakao.ydt.reviewinsight.service;

import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.entity.BizReview;
import com.jiakao.ydt.reviewinsight.dto.InsightDimensionVO;
import com.jiakao.ydt.reviewinsight.dto.InsightTagVO;
import com.jiakao.ydt.reviewinsight.dto.ReviewInsightVO;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 0-LLM 确定性 5 维口碑词典统计与脱敏标签底座（#5）。
 *
 * <p>覆盖 {@code PATIENCE}（教学耐心）、{@code BOOKING}（约车响应）、{@code FACILITY}（场地车况）、
 * {@code PRICING}（收费透明）、{@code EFFICIENCY}（拿证效率）5 维；无提及维度严格返回
 * {@code mentionCount = 0} 且 {@code score = null}，绝不造假。</p>
 */
@Component
public class ReviewLexiconAnalyzer {

    public static final String DIM_PATIENCE = "PATIENCE";
    public static final String DIM_BOOKING = "BOOKING";
    public static final String DIM_FACILITY = "FACILITY";
    public static final String DIM_PRICING = "PRICING";
    public static final String DIM_EFFICIENCY = "EFFICIENCY";

    private static final int MAX_TAGS = 5;

    private static final List<DimensionSpec> DIMENSIONS = List.of(
            new DimensionSpec(
                    DIM_PATIENCE,
                    "教学耐心",
                    List.of(
                            new TagRule("教学耐心", Pattern.compile(
                                    "(?<!(?:不|没|没有|不够|缺乏))耐心|态度好|态度很好|态度不错|和蔼|脾气好|从不发脾气|不凶|不骂人|温柔")),
                            new TagRule("讲解清晰", Pattern.compile(
                                    "讲解清晰|讲得清楚|讲得很细|讲解细致|指导到位|通俗易懂|方法好|技巧实用|细致")),
                            new TagRule("认真负责", Pattern.compile(
                                    "认真负责|很负责|非常负责|负责任|敬业|尽责|用心"))),
                    List.of(
                            new TagRule("沟通态度待改善", Pattern.compile(
                                    "(?:不|没|没有|不够|缺乏)耐心|脾气急|脾气暴|脾气差|态度差|态度不好|(?<!(?:从不|绝不|不))凶|(?<!(?:从不|绝不|不))骂人|吼人|不耐烦|(?<!(?:从不|绝不|不))敷衍")))),
            new DimensionSpec(
                    DIM_BOOKING,
                    "约车响应",
                    List.of(
                            new TagRule("约车响应快", Pattern.compile(
                                    "约车方便|约车快|约车容易|好约车|响应快|排班合理|安排及时|随约随练|不用排队|不必排队|无需排队|不排队|时间灵活|练车时间足"))),
                    List.of(
                            new TagRule("约车排队久", Pattern.compile(
                                    "约车难|不好约|难约|(?<!(?:不用|不必|无需|不))排队|等很久|排不上|排班紧|约不上|练车时间短|响应慢|回复慢")),
                            new TagRule("排期不够稳定", Pattern.compile(
                                    "临时调整|临时改期|临时取消|频繁改期|改时间|爽约|排期不稳|排班乱|时间不固定|经常改期")))),
            new DimensionSpec(
                    DIM_FACILITY,
                    "场地车况",
                    List.of(
                            new TagRule("场地车况好", Pattern.compile(
                                    "场地大|场地好|场地规范|场地干净|环境好|车况好|车况新|车很新|新车|空调足|设备齐全|训练场规范|模拟考场"))),
                    List.of(
                            new TagRule("场地车况待改善", Pattern.compile(
                                    "车旧|车破|车况差|空调不凉|没空调|场地小|场地旧|场地差|设施老旧|离得远|太偏")))),
            new DimensionSpec(
                    DIM_PRICING,
                    "收费透明",
                    List.of(
                            new TagRule("收费透明", Pattern.compile(
                                    "收费透明|价格透明|明码标价|没有隐形消费|无隐形消费|不乱收费|无乱收费|没有乱收费|性价比高|价格合理|价格公道|费用透明|无额外收费|不吃拿卡要"))),
                    List.of(
                            new TagRule("费用透明度待改善", Pattern.compile(
                                    "(?<!(?:没有|无|绝不|从不|不))(?:乱收费|隐形消费|额外收费|变相收费|吃拿卡要)|中途加价|收费不透明|太贵|费用高|补考费贵|诱导消费")))),
            new DimensionSpec(
                    DIM_EFFICIENCY,
                    "拿证效率",
                    List.of(
                            new TagRule("拿证高效", Pattern.compile(
                                    "一把过|一次过|一次通过|拿证快|出证快|通过率高|效率高|进度快|顺利拿证|满分过"))),
                    List.of(
                            new TagRule("拿证进度偏慢", Pattern.compile(
                                    "拿证慢|拖延|进度慢|约考慢|挂科|没过|拖了很久|周期长|积压")),
                            new TagRule("模拟练习偏少", Pattern.compile(
                                    "模拟(?:练习)?(?:偏少|不足|不够|太少)|实操偏少|考前模拟少|练车(?:偏少|不够|太少)"))))
    );

    public AnalysisResult analyze(String targetType, Long targetId, List<BizReview> rawReviews) {
        String normalizedType = normalizeTargetType(targetType);
        long safeTargetId = targetId == null ? 0L : targetId;
        List<BizReview> validReviews = filterValidReviews(rawReviews);
        String sourceHash = computeSourceHash(normalizedType, safeTargetId, validReviews);

        if (validReviews.isEmpty()) {
            return new AnalysisResult(
                    normalizedType,
                    safeTargetId,
                    ReviewInsightVO.STATUS_EMPTY,
                    0,
                    0,
                    0.0,
                    null,
                    sourceHash,
                    "暂无学员评价，积累评价后将自动生成多维口碑洞察。",
                    emptyDimensions(),
                    List.of(),
                    List.of());
        }

        double starSum = 0.0;
        int textCount = 0;
        Long lastReviewId = null;

        Map<String, DimensionAccumulator> dimAcc = new LinkedHashMap<>();
        for (DimensionSpec spec : DIMENSIONS) {
            dimAcc.put(spec.key(), new DimensionAccumulator());
        }
        Map<String, Integer> proCounts = new LinkedHashMap<>();
        Map<String, Integer> conCounts = new LinkedHashMap<>();

        for (BizReview review : validReviews) {
            double star = effectiveStar(normalizedType, review);
            starSum += star;
            if (review.getId() != null && (lastReviewId == null || review.getId() > lastReviewId)) {
                lastReviewId = review.getId();
            }

            String text = sanitizeReviewText(review.getContent());
            if (text.isEmpty()) {
                continue;
            }
            textCount++;

            for (DimensionSpec spec : DIMENSIONS) {
                boolean posHit = false;
                boolean negHit = false;
                Set<String> matchedPros = new LinkedHashSet<>();
                Set<String> matchedCons = new LinkedHashSet<>();

                for (TagRule rule : spec.positiveRules()) {
                    if (rule.pattern().matcher(text).find()) {
                        posHit = true;
                        matchedPros.add(rule.label());
                    }
                }
                for (TagRule rule : spec.negativeRules()) {
                    if (rule.pattern().matcher(text).find()) {
                        negHit = true;
                        matchedCons.add(rule.label());
                    }
                }

                for (String label : matchedPros) {
                    proCounts.merge(label, 1, Integer::sum);
                }
                for (String label : matchedCons) {
                    conCounts.merge(label, 1, Integer::sum);
                }

                if (posHit || negHit) {
                    double dimScore;
                    if (posHit && !negHit) {
                        dimScore = clamp((star + 5.0) / 2.0, 4.0, 5.0);
                    } else if (!posHit) {
                        dimScore = clamp((star + 1.5) / 2.0, 1.0, 3.5);
                    } else {
                        dimScore = clamp((star + 3.0) / 2.0, 2.0, 4.0);
                    }
                    dimAcc.get(spec.key()).add(dimScore);
                }
            }
        }

        int reviewCount = validReviews.size();
        double avgStars = round(starSum / reviewCount, 2);

        List<InsightDimensionVO> dimensions = new ArrayList<>(DIMENSIONS.size());
        for (DimensionSpec spec : DIMENSIONS) {
            DimensionAccumulator acc = dimAcc.get(spec.key());
            Double score = acc.count == 0 ? null : round(acc.sum / acc.count, 1);
            dimensions.add(new InsightDimensionVO(spec.key(), spec.label(), score, acc.count));
        }

        List<InsightTagVO> pros = topTags(proCounts);
        List<InsightTagVO> cons = topTags(conCounts);
        String summaryText = buildDeterministicSummary(normalizedType, reviewCount, avgStars, pros, cons);

        return new AnalysisResult(
                normalizedType,
                safeTargetId,
                ReviewInsightVO.STATUS_READY,
                reviewCount,
                textCount,
                avgStars,
                lastReviewId,
                sourceHash,
                summaryText,
                List.copyOf(dimensions),
                pros,
                cons);
    }

    public List<InsightDimensionVO> emptyDimensions() {
        return DIMENSIONS.stream()
                .map(d -> new InsightDimensionVO(d.key(), d.label(), null, 0))
                .toList();
    }

    public ReviewInsightVO emptyInsight(String targetType, Long targetId, LocalDateTime now) {
        return new ReviewInsightVO(
                normalizeTargetType(targetType),
                targetId == null ? 0L : targetId,
                ReviewInsightVO.STATUS_EMPTY,
                0,
                0,
                0.0,
                "暂无学员评价，积累评价后将自动生成多维口碑洞察。",
                emptyDimensions(),
                List.of(),
                List.of(),
                false,
                now);
    }

    public String sanitizeReviewText(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String redacted = RoleAgentSensitiveDataPolicy.readableTableNames(
                RoleAgentSensitiveDataPolicy.redactModelText(raw));
        return redacted.replaceAll("[\\r\\n\\t]+", " ").trim();
    }

    private List<BizReview> filterValidReviews(List<BizReview> rawReviews) {
        if (rawReviews == null || rawReviews.isEmpty()) {
            return List.of();
        }
        List<BizReview> valid = new ArrayList<>();
        for (BizReview r : rawReviews) {
            if (r == null || Integer.valueOf(1).equals(r.getHidden())) {
                continue;
            }
            if (r.getSchoolStars() == null && r.getCoachStars() == null) {
                continue;
            }
            valid.add(r);
        }
        valid.sort(Comparator.comparing(BizReview::getId, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(BizReview::getCreateTime, Comparator.nullsLast(Comparator.naturalOrder())));
        return valid;
    }

    private double effectiveStar(String targetType, BizReview review) {
        Integer s = review.getSchoolStars();
        Integer c = review.getCoachStars();
        if ("SCHOOL".equals(targetType)) {
            int val = s != null ? s : (c != null ? c : 5);
            return clamp(val, 1.0, 5.0);
        }
        if ("COACH".equals(targetType)) {
            int val = c != null ? c : (s != null ? s : 5);
            return clamp(val, 1.0, 5.0);
        }
        if (s != null && c != null) {
            return (clamp(s, 1.0, 5.0) + clamp(c, 1.0, 5.0)) / 2.0;
        }
        int val = s != null ? s : (c != null ? c : 5);
        return clamp(val, 1.0, 5.0);
    }

    private List<InsightTagVO> topTags(Map<String, Integer> counts) {
        if (counts.isEmpty()) {
            return List.of();
        }
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry::getKey))
                .limit(MAX_TAGS)
                .map(e -> new InsightTagVO(e.getKey(), e.getValue()))
                .toList();
    }

    private String buildDeterministicSummary(
            String targetType,
            int reviewCount,
            double avgStars,
            List<InsightTagVO> pros,
            List<InsightTagVO> cons) {
        String subject = switch (targetType) {
            case "COACH" -> "该教练";
            case "PLATFORM" -> "全平台";
            default -> "该驾校";
        };
        String starStr = BigDecimal.valueOf(avgStars).setScale(2, RoundingMode.HALF_UP).toPlainString();
        StringBuilder sb = new StringBuilder();
        sb.append(subject).append("累计 ").append(reviewCount).append(" 条评价（均分 ").append(starStr).append(" 分）");
        if (!pros.isEmpty() && !cons.isEmpty()) {
            sb.append("，学员普遍认可").append(joinTopLabels(pros, 2))
                    .append("，少数反馈").append(joinTopLabels(cons, 2)).append("。");
        } else if (!pros.isEmpty()) {
            sb.append("，学员普遍认可").append(joinTopLabels(pros, 2)).append("，整体口碑表现稳定。");
        } else if (!cons.isEmpty()) {
            sb.append("，学员主要反馈").append(joinTopLabels(cons, 2)).append("，建议针对性优化体验。");
        } else {
            sb.append("，当前以星级打分为主，积累更多文字评价后将自动细化优缺点标签。");
        }
        return sb.toString();
    }

    private static String joinTopLabels(List<InsightTagVO> tags, int limit) {
        StringBuilder sb = new StringBuilder();
        int count = Math.min(limit, tags.size());
        for (int i = 0; i < count; i++) {
            sb.append('「').append(tags.get(i).label()).append('」');
        }
        return sb.toString();
    }

    private String computeSourceHash(String targetType, long targetId, List<BizReview> sortedReviews) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update((targetType + ":" + targetId + ":" + sortedReviews.size() + "\n").getBytes(StandardCharsets.UTF_8));
            for (BizReview r : sortedReviews) {
                String line = Objects.toString(r.getId(), "")
                        + "|" + Objects.toString(r.getSchoolStars(), "")
                        + "|" + Objects.toString(r.getCoachStars(), "")
                        + "|" + sanitizeReviewText(r.getContent()) + "\n";
                md.update(line.getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String normalizeTargetType(String raw) {
        if (raw == null) {
            return "SCHOOL";
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private static double clamp(double val, double min, double max) {
        return Math.max(min, Math.min(max, val));
    }

    private static double round(double val, int scale) {
        if (!Double.isFinite(val)) {
            return 0.0;
        }
        return BigDecimal.valueOf(val).setScale(scale, RoundingMode.HALF_UP).doubleValue();
    }

    private record TagRule(String label, Pattern pattern) {
    }

    private record DimensionSpec(
            String key,
            String label,
            List<TagRule> positiveRules,
            List<TagRule> negativeRules) {
    }

    private static final class DimensionAccumulator {
        int count;
        double sum;

        void add(double score) {
            count++;
            sum += score;
        }
    }

    public record AnalysisResult(
            String targetType,
            Long targetId,
            String status,
            int reviewCount,
            int textReviewCount,
            double avgStars,
            Long lastReviewId,
            String sourceHash,
            String summaryText,
            List<InsightDimensionVO> dimensions,
            List<InsightTagVO> pros,
            List<InsightTagVO> cons) {

        public ReviewInsightVO toDeterministicVo(LocalDateTime generatedAt) {
            return new ReviewInsightVO(
                    targetType,
                    targetId,
                    status,
                    reviewCount,
                    textReviewCount,
                    avgStars,
                    summaryText,
                    dimensions,
                    pros,
                    cons,
                    false,
                    generatedAt);
        }
    }
}
