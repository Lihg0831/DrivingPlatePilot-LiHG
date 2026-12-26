package com.jiakao.ydt.questionai;

import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.questionai.service.QuestionTextDuplicateScorer;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class QuestionTextDuplicateScorerTest {

    private final QuestionTextDuplicateScorer scorer = new QuestionTextDuplicateScorer();

    @Test
    void exactNormalizedTitleScoresOneAndPreservesNumericTrafficRuleFeatures() {
        double exact = scorer.score(
                "高速公路最高车速不得超过120km/h？",
                "高速公路最高车速不得超过１２０ＫＭ/Ｈ。");
        assertThat(exact).isEqualTo(1.0);

        // Numeric features 120km/h vs 60km/h are retained in extracted features
        var feats120 = scorer.extractFeatures("高速公路最高车速不得超过120km/h");
        var feats60 = scorer.extractFeatures("高速公路最低车速不得低于60km/h");
        assertThat(feats120).contains("n:120");
        assertThat(feats60).contains("n:60");
        assertThat(scorer.score("高速公路最高车速不得超过120km/h", "高速公路最低车速不得低于60km/h"))
                .isLessThan(0.75);
    }

    @Test
    void auditInvertedIndexPartitionsBySubjectAndFindsExactAndHighBigramPairs() {
        BizQuestion q1 = q(1L, 1, "机动车在高速公路上发生故障，警告标志应当设置在故障车来车方向150米以外");
        BizQuestion q2 = q(2L, 1, "机动车在高速公路上发生故障，警告标志应当设置在故障车来车方向150米以外。");
        BizQuestion q3 = q(3L, 1, "机动车在高速公路上发生故障时，警告标志应设置在故障车来车方向150米之外");
        // Same text but different subject (subject=4) must NOT be paired with subject=1
        BizQuestion q4 = q(4L, 4, "机动车在高速公路上发生故障，警告标志应当设置在故障车来车方向150米以外");
        BizQuestion q5 = q(5L, 1, "酒后驾驶营运机动车一次记12分并吊销驾驶证");

        List<QuestionTextDuplicateScorer.AuditDuplicatePair> pairs = scorer.findDuplicatePairsForAudit(
                List.of(q1, q2, q3, q4, q5), 0.65, 20, 50_000, 1_500L);

        assertThat(pairs).isNotEmpty();
        assertThat(pairs).anyMatch(p -> p.questionA().getId().equals(1L) && p.questionB().getId().equals(2L)
                && "EXACT".equals(p.matchType()) && p.similarity() == 1.0);
        assertThat(pairs).anyMatch(p -> p.questionA().getId().equals(1L) && p.questionB().getId().equals(3L)
                && "BIGRAM".equals(p.matchType()));
        assertThat(pairs).noneMatch(p -> p.questionA().getId().equals(4L) || p.questionB().getId().equals(4L));
        assertThat(pairs).noneMatch(p -> p.questionA().getId().equals(5L) || p.questionB().getId().equals(5L));
    }

    @Test
    void doesNotCollidePairKeysAndDoesNotBreakOnSingleItemFirstSubjectBucket() {
        // P0 #4: first subject bucket (subject=1) has only 1 question -> must continue to subject=4 instead of breaking
        BizQuestion loneSubj1 = q(99L, 1, "科目一仅有这一道唯一题干内容");

        // P0 #3: IDs (1,3), (1,5), (1,7) previously collided in pairKey bit-xor formula
        String baseTitle = "驾驶机动车在高速公路上倒车、逆行、穿越中央分隔带掉头的，一次记12分";
        BizQuestion q1 = q(1L, 4, baseTitle);
        BizQuestion q3 = q(3L, 4, baseTitle + "。");
        BizQuestion q5 = q(5L, 4, baseTitle + "！");
        BizQuestion q7 = q(7L, 4, baseTitle + "？");

        List<QuestionTextDuplicateScorer.AuditDuplicatePair> pairs = scorer.findDuplicatePairsForAudit(
                List.of(loneSubj1, q1, q3, q5, q7), 0.65, 20, 50_000, 1_500L);

        assertThat(pairs).hasSize(6); // C(4, 2) = 6 exact pairs
        assertThat(pairs).anyMatch(p -> p.questionA().getId().equals(1L) && p.questionB().getId().equals(3L));
        assertThat(pairs).anyMatch(p -> p.questionA().getId().equals(1L) && p.questionB().getId().equals(5L));
        assertThat(pairs).anyMatch(p -> p.questionA().getId().equals(1L) && p.questionB().getId().equals(7L));
    }

    private static BizQuestion q(Long id, int subject, String title) {
        BizQuestion q = new BizQuestion();
        q.setId(id);
        q.setSubject(subject);
        q.setQType(2);
        q.setTitle(title);
        q.setAnswer("A");
        return q;
    }
}
