package com.jiakao.ydt.agent.tool;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.BizMockExamMapper;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MockExamStatsToolTest {

    private BizMockExamMapper mockExamMapper;
    private QuestionQueryService questionQueryService;
    private MockExamStatsTool tool;

    @BeforeEach
    void setUp() {
        mockExamMapper = mock(BizMockExamMapper.class);
        questionQueryService = mock(QuestionQueryService.class);
        tool = new MockExamStatsTool(mockExamMapper, questionQueryService);
    }

    @Test
    void rejectsSubjectsOutsideTheoryScope() {
        assertThatThrownBy(() -> tool.execute(context(501L, 2)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("subject 只能是 1 或 4");
    }

    @Test
    void aggregatesOnlyTheCurrentUsersExamHistory() {
        BizMockExam current = exam(501L, 1, 82, "[{\"question_id\":11,\"correct\":false}]");
        LocalDateTime recentTime = LocalDateTime.now().minusDays(1);
        current.setCreateTime(recentTime);
        BizMockExam anotherUser = exam(502L, 1, 99, "[]");
        anotherUser.setCreateTime(recentTime);
        when(mockExamMapper.selectList(any())).thenReturn(List.of(current, anotherUser));

        BizQuestion question = question(11L, 1, "交通标志", 1);
        when(questionQueryService.mapByIds(any())).thenReturn(Map.of(11L, question));

        MockExamStatsTool.Stats stats = tool.execute(context(501L, 1));

        assertThat(stats.examCount()).isEqualTo(1);
        assertThat(stats.latestScore()).isEqualTo(82);
        assertThat(stats.averageScore()).isEqualTo(82.0);
        assertThat(stats.recentScores()).containsExactly(82);
        assertThat(stats.wrongQuestionIds()).containsExactly(11L);
        assertThat(stats.weakChapters()).containsExactly("交通标志");
        verify(mockExamMapper).selectList(any());
    }

    @Test
    void roundsAverageScoreAndPassRateToAtMostTwoDecimalPlaces() {
        List<Integer> sevenScores = List.of(82, 80, 80, 88, 92, 90, 94);
        LocalDateTime base = LocalDateTime.now().minusDays(7);
        List<BizMockExam> rows = new java.util.ArrayList<>();
        for (int i = 0; i < sevenScores.size(); i++) {
            BizMockExam item = exam(501L, 1, sevenScores.get(i), "[]");
            item.setCreateTime(base.plusHours(i));
            rows.add(item);
        }
        when(mockExamMapper.selectList(any())).thenReturn(rows);
        when(questionQueryService.mapByIds(any())).thenReturn(Map.of());

        MockExamStatsTool.Stats stats = tool.execute(context(501L, 1));

        assertThat(stats.examCount()).isEqualTo(7);
        assertThat(stats.averageScore()).isEqualTo(86.57);
        assertThat(stats.passRate()).isEqualTo(42.86);
    }

    private DrivingAgentToolContext context(Long userId, Integer subject) {
        SecurityUser user = new SecurityUser(userId, "student", "", "STUDENT", null, true);
        return new DrivingAgentToolContext(user, new DrivingAgentRequest(subject, 30, "复习建议", 3), Map.of());
    }

    private BizMockExam exam(Long userId, Integer subject, Integer score, String detailJson) {
        BizMockExam exam = new BizMockExam();
        exam.setUserId(userId);
        exam.setSubject(subject);
        exam.setScore(score);
        exam.setTotalCount(50);
        exam.setCorrectCount(score * 50 / 100);
        exam.setDetailJson(detailJson);
        return exam;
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
