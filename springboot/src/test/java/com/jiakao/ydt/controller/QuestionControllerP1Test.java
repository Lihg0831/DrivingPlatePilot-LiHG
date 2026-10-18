package com.jiakao.ydt.controller;

import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.service.QuestionQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuestionControllerP1Test {

    @Test
    void rejectsUnsupportedSubjectAnswerAndOversizedFieldsBeforeInsert() {
        BizQuestionMapper mapper = mock(BizQuestionMapper.class);
        QuestionController controller = new QuestionController(mapper, mock(QuestionQueryService.class));

        BizQuestion invalidSubject = validQuestion();
        invalidSubject.setSubject(2);
        assertThatThrownBy(() -> controller.create(invalidSubject))
                .hasMessageContaining("subject");

        BizQuestion invalidAnswer = validQuestion();
        invalidAnswer.setAnswer("ABCDE");
        invalidAnswer.setQType(1);
        assertThatThrownBy(() -> controller.create(invalidAnswer))
                .hasMessageContaining("answer");

        BizQuestion oversizedChapter = validQuestion();
        oversizedChapter.setChapter("x".repeat(65));
        assertThatThrownBy(() -> controller.create(oversizedChapter))
                .hasMessageContaining("chapter");
        verify(mapper, never()).insert(any());
    }

    @Test
    void rejectsInvalidPaginationAndAllowsMaximumPageSize() {
        BizQuestionMapper mapper = mock(BizQuestionMapper.class);
        QuestionController controller = new QuestionController(mapper, mock(QuestionQueryService.class));

        assertThatThrownBy(() -> controller.page(0, 10, null))
                .hasMessageContaining("分页参数");
        assertThatThrownBy(() -> controller.page(1, 0, null))
                .hasMessageContaining("分页参数");
        assertThatThrownBy(() -> controller.page(1, 101, null))
                .hasMessageContaining("分页参数");

        when(mapper.selectPage(any(), any())).thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 100));
        assertThat(controller.page(1, 100, null)).isNotNull();
        verify(mapper).selectPage(any(), any());
    }

    @Test
    void excelImportIsDeclaredTransactionalSoAnyFailedRowRollsBackTheBatch() throws Exception {
        Method method = QuestionController.class.getMethod(
                "importExcel", org.springframework.web.multipart.MultipartFile.class);

        assertThat(method.isAnnotationPresent(Transactional.class)).isTrue();
        assertThat(Transactional.class.getAnnotation(java.lang.annotation.Retention.class)).isNotNull();
    }

    private BizQuestion validQuestion() {
        BizQuestion question = new BizQuestion();
        question.setSubject(1);
        question.setQType(1);
        question.setTitle("题目");
        question.setOptionA("A");
        question.setOptionB("B");
        question.setAnswer("A");
        question.setChapter("安全法");
        return question;
    }
}
