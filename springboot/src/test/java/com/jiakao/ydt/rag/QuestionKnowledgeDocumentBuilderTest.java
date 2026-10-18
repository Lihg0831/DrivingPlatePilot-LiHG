package com.jiakao.ydt.rag;

import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.rag.model.KnowledgeDocument;
import com.jiakao.ydt.rag.service.QuestionKnowledgeDocumentBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QuestionKnowledgeDocumentBuilderTest {

    private QuestionKnowledgeDocumentBuilder builder;

    @BeforeEach
    void setUp() {
        builder = new QuestionKnowledgeDocumentBuilder();
    }

    @Test
    void buildsStableQuestionDocumentWithReadableDrivingLabels() {
        BizQuestion question = question(42L, 1, 3, "安全法", "下列说法正确的是？",
                "A", "B", "C", "D", "AC", "解析");

        KnowledgeDocument document = builder.build(question);

        assertThat(document.id()).isEqualTo("question:42");
        assertThat(document.content()).contains(
                "科目：科目一",
                "题型：多选",
                "章节：安全法",
                "题目：下列说法正确的是？",
                "答案：AC",
                "解析：解析");
        assertThat(document.metadata())
                .containsEntry("sourceType", "biz_question")
                .containsEntry("questionId", 42L)
                .containsKey("contentHash");
    }

    @Test
    void omitsBlankOptionalFieldsInsteadOfWritingNullText() {
        BizQuestion question = question(43L, 4, 2, "", "判断题",
                null, null, null, null, "B", null);

        KnowledgeDocument document = builder.build(question);

        assertThat(document.content()).contains("科目：科目四", "题型：判断", "题目：判断题", "答案：B");
        assertThat(document.content()).doesNotContain("章节：", "选项：", "解析：null");
    }

    @Test
    void rejectsQuestionWithoutAnId() {
        BizQuestion question = question(null, 1, 1, "章节", "题目", null, null, null, null, "A", null);

        assertThatThrownBy(() -> builder.build(question))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("question.id is required");
    }

    private static BizQuestion question(Long id, int subject, int qType, String chapter,
                                        String title, String optionA, String optionB,
                                        String optionC, String optionD, String answer,
                                        String analysis) {
        BizQuestion question = new BizQuestion();
        question.setId(id);
        question.setSubject(subject);
        question.setQType(qType);
        question.setChapter(chapter);
        question.setTitle(title);
        question.setOptionA(optionA);
        question.setOptionB(optionB);
        question.setOptionC(optionC);
        question.setOptionD(optionD);
        question.setAnswer(answer);
        question.setAnalysis(analysis);
        return question;
    }
}
