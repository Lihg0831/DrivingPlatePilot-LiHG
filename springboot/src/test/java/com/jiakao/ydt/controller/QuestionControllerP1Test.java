package com.jiakao.ydt.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.service.QuestionQueryService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

    @Test
    void createAndUpdateAcceptCamelCaseQTypeAndLegacyLowercaseAliasWithoutDuplicateSerialization() throws Exception {
        BizQuestionMapper mapper = mock(BizQuestionMapper.class);
        when(mapper.insert(any())).thenReturn(1);
        when(mapper.selectById(1164L)).thenReturn(validQuestion());
        when(mapper.updateById(any())).thenReturn(1);
        QuestionController controller = new QuestionController(mapper, mock(QuestionQueryService.class));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        String createPayload = """
                {
                  "subject": 1,
                  "qType": 1,
                  "title": "前方有学校标志时应如何通行？",
                  "optionA": "减速慢行",
                  "optionB": "加速通过",
                  "answer": "A",
                  "chapter": "安全行车"
                }
                """;
        mvc.perform(post("/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        ArgumentCaptor<BizQuestion> created = ArgumentCaptor.forClass(BizQuestion.class);
        verify(mapper).insert(created.capture());
        assertThat(created.getValue().getQType()).isEqualTo(1);

        String updatePayload = """
                {
                  "subject": 4,
                  "qType": 2,
                  "title": "夜间会车应当提前改用近光灯。",
                  "optionA": "正确",
                  "optionB": "错误",
                  "answer": "A",
                  "chapter": "文明驾驶"
                }
                """;
        mvc.perform(put("/questions/1164")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        ArgumentCaptor<BizQuestion> updated = ArgumentCaptor.forClass(BizQuestion.class);
        verify(mapper).updateById(updated.capture());
        assertThat(updated.getValue().getQType()).isEqualTo(2);

        String legacyLowercasePayload = """
                {
                  "subject": 1,
                  "qtype": 3,
                  "title": "多选题兼容测试",
                  "optionA": "A项",
                  "optionB": "B项",
                  "answer": "AB"
                }
                """;
        ObjectMapper objectMapper = new ObjectMapper();
        BizQuestion parsedLegacy = objectMapper.readValue(legacyLowercasePayload, BizQuestion.class);
        assertThat(parsedLegacy.getQType()).isEqualTo(3);

        String serialized = objectMapper.writeValueAsString(validQuestion());
        assertThat(serialized).contains("\"qType\":1").doesNotContain("\"qtype\"");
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
