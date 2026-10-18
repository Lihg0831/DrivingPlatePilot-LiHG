package com.jiakao.ydt.agent.tool;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizWrongBook;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.QuestionQueryService;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WrongBookToolTest {

    private BizWrongBookMapper wrongBookMapper;
    private QuestionQueryService questionQueryService;
    private WrongBookTool tool;

    @BeforeEach
    void setUp() {
        wrongBookMapper = mock(BizWrongBookMapper.class);
        questionQueryService = mock(QuestionQueryService.class);
        tool = new WrongBookTool(wrongBookMapper, questionQueryService);
    }

    @Test
    void rejectsUnsupportedSubjects() {
        assertThatThrownBy(() -> tool.execute(context(501L, 3)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("subject 只能是 1 或 4");
    }

    @Test
    void returnsOnlyCurrentUsersWrongQuestionsAndJoinsQuestionMetadata() {
        BizWrongBook current = wrong(501L, 11L, 4);
        BizWrongBook anotherUser = wrong(502L, 12L, 9);
        when(wrongBookMapper.selectList(any())).thenReturn(List.of(current, anotherUser));

        BizQuestion first = question(11L, 1, "交通标志", 1);
        BizQuestion second = question(12L, 4, "高速公路", 2);
        when(questionQueryService.mapByIds(any())).thenReturn(Map.of(11L, first, 12L, second));

        WrongBookTool.Result result = tool.execute(context(501L, 1));

        assertThat(result.questionCount()).isEqualTo(1);
        assertThat(result.totalWrongTimes()).isEqualTo(4);
        assertThat(result.items()).extracting(WrongBookTool.Item::questionId).containsExactly(11L);
        assertThat(result.chapterCounts()).containsEntry("交通标志", 1);
    }

    private DrivingAgentToolContext context(Long userId, Integer subject) {
        SecurityUser user = new SecurityUser(userId, "student", "", "STUDENT", null, true);
        return new DrivingAgentToolContext(user, new DrivingAgentRequest(subject, 30, "复习建议", 3), Map.of());
    }

    private BizWrongBook wrong(Long userId, Long questionId, Integer times) {
        BizWrongBook wrong = new BizWrongBook();
        wrong.setUserId(userId);
        wrong.setQuestionId(questionId);
        wrong.setWrongTimes(times);
        wrong.setLastWrongAt(LocalDateTime.now().minusDays(1));
        return wrong;
    }

    private BizQuestion question(Long id, Integer subject, String chapter, Integer qType) {
        BizQuestion question = new BizQuestion();
        question.setId(id);
        question.setSubject(subject);
        question.setChapter(chapter);
        question.setQType(qType);
        question.setTitle("测试题");
        return question;
    }
}
