package com.jiakao.ydt.reviewinsight;

import com.jiakao.ydt.entity.BizReview;
import com.jiakao.ydt.reviewinsight.dto.InsightDimensionVO;
import com.jiakao.ydt.reviewinsight.dto.InsightTagVO;
import com.jiakao.ydt.reviewinsight.service.ReviewLexiconAnalyzer;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class ReviewLexiconAnalyzerTest {

    private final ReviewLexiconAnalyzer analyzer = new ReviewLexiconAnalyzer();

    @Test
    void analyzesFiveDimensionsWithNullScoreForUnmentionedDimensionsAndHandlesNegation() {
        BizReview r1 = review(1L, 10L, 100L, 5, 5,
                "教练非常耐心细致，讲解清晰，而且收费透明没有隐形消费，不乱收费，一次通过拿证很快！");
        BizReview r2 = review(2L, 10L, 100L, 4, 4,
                "教练脾气好从不发脾气，也不用排队，就是周末约车有点排班紧，联系13812345678");
        BizReview r3 = review(3L, 10L, 100L, 2, 2,
                "客服回复慢，周末约车排队久，不耐心");

        ReviewLexiconAnalyzer.AnalysisResult res = analyzer.analyze("SCHOOL", 10L, List.of(r1, r2, r3));

        assertThat(res.status()).isEqualTo("READY");
        assertThat(res.reviewCount()).isEqualTo(3);
        assertThat(res.textReviewCount()).isEqualTo(3);
        assertThat(res.avgStars()).isEqualTo(3.67);
        assertThat(res.lastReviewId()).isEqualTo(3L);
        assertThat(res.sourceHash()).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(res.dimensions()).hasSize(5);

        Map<String, InsightDimensionVO> dims = res.dimensions().stream()
                .collect(Collectors.toMap(InsightDimensionVO::key, Function.identity()));
        assertThat(dims.keySet()).containsExactlyInAnyOrder(
                "PATIENCE", "BOOKING", "FACILITY", "PRICING", "EFFICIENCY");

        // FACILITY was never mentioned -> must be null score & 0 mentions (never fabricated)
        assertThat(dims.get("FACILITY").mentionCount()).isZero();
        assertThat(dims.get("FACILITY").score()).isNull();

        // PATIENCE mentioned in r1 (+), r2 (+), r3 (-)
        assertThat(dims.get("PATIENCE").mentionCount()).isEqualTo(3);
        assertThat(dims.get("PATIENCE").score()).isNotNull().isBetween(1.0, 5.0);

        // PRICING negation ("没有隐形消费", "不乱收费") must count as POSITIVE, not negative!
        assertThat(dims.get("PRICING").mentionCount()).isEqualTo(1);
        assertThat(dims.get("PRICING").score()).isGreaterThanOrEqualTo(4.5);
        assertThat(res.pros()).extracting(InsightTagVO::label).contains("收费透明", "教学耐心");
        assertThat(res.cons()).extracting(InsightTagVO::label).doesNotContain("费用透明度待改善");
        assertThat(res.cons()).extracting(InsightTagVO::label).contains("约车排队久");

        // No PII leaked in summary or tags
        assertThat(res.summaryText()).doesNotContain("13812345678");
        assertThat(res.pros()).allSatisfy(t -> assertThat(t.count()).isNotNull().isPositive());
        assertThat(res.cons()).allSatisfy(t -> assertThat(t.count()).isNotNull().isPositive());
    }

    @Test
    void returnsEmptyStatusAndFiveNullScoreDimensionsWhenNoReviewsExist() {
        ReviewLexiconAnalyzer.AnalysisResult res = analyzer.analyze("COACH", 99L, List.of());

        assertThat(res.status()).isEqualTo("EMPTY");
        assertThat(res.reviewCount()).isZero();
        assertThat(res.textReviewCount()).isZero();
        assertThat(res.avgStars()).isEqualTo(0.0);
        assertThat(res.lastReviewId()).isNull();
        assertThat(res.pros()).isEmpty();
        assertThat(res.cons()).isEmpty();
        assertThat(res.dimensions()).hasSize(5);
        assertThat(res.dimensions()).allSatisfy(d -> {
            assertThat(d.score()).isNull();
            assertThat(d.mentionCount()).isZero();
        });
    }

    @Test
    void sourceHashIsOrderIndependentAndChangesWhenReviewContentChanges() {
        BizReview a = review(1L, 10L, 100L, 5, 5, "教学很耐心");
        BizReview b = review(2L, 10L, 100L, 4, 5, "场地很规范");
        BizReview bChanged = review(2L, 10L, 100L, 4, 5, "场地很规范，车况很好");

        String h1 = analyzer.analyze("SCHOOL", 10L, List.of(a, b)).sourceHash();
        String h2 = analyzer.analyze("SCHOOL", 10L, List.of(b, a)).sourceHash();
        String h3 = analyzer.analyze("SCHOOL", 10L, List.of(a, bChanged)).sourceHash();

        assertThat(h1).isEqualTo(h2);
        assertThat(h1).isNotEqualTo(h3);
    }

    private static BizReview review(Long id, Long schoolId, Long coachId, int schoolStars, int coachStars, String content) {
        BizReview r = new BizReview();
        r.setId(id);
        r.setSchoolId(schoolId);
        r.setCoachId(coachId);
        r.setSchoolStars(schoolStars);
        r.setCoachStars(coachStars);
        r.setContent(content);
        r.setCreateTime(LocalDateTime.of(2026, 12, 20, 10, 0));
        return r;
    }
}
