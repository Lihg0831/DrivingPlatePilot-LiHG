package com.jiakao.ydt.service;

import com.jiakao.ydt.entity.BizQuestion;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class QuestionQueryServiceCacheCompatibilityTest {

    @Test
    void findsQuestionWhenRedisJsonDeserializesNumericMapKeyAsString() {
        BizQuestion question = question(11L);

        BizQuestion actual = QuestionQueryService.questionById(Map.of("11", question), 11L);

        assertThat(actual).isSameAs(question);
    }

    @Test
    void keepsNumericMapKeyLookupAndReturnsNullForMissingQuestion() {
        BizQuestion question = question(11L);

        assertThat(QuestionQueryService.questionById(Map.of(11L, question), 11L))
                .isSameAs(question);
        assertThat(QuestionQueryService.questionById(Map.of("11", question), 12L))
                .isNull();
    }

    private BizQuestion question(Long id) {
        BizQuestion question = new BizQuestion();
        question.setId(id);
        return question;
    }
}
