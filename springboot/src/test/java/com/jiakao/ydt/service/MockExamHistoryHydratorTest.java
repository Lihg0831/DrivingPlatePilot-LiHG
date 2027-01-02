package com.jiakao.ydt.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MockExamHistoryHydratorTest {

    private QuestionQueryService questionQueryService;
    private BizMockExamMapper mockExamMapper;
    private MockExamHistoryHydrator hydrator;

    @BeforeEach
    void setUp() {
        questionQueryService = mock(QuestionQueryService.class);
        mockExamMapper = mock(BizMockExamMapper.class);
        hydrator = new MockExamHistoryHydrator(
                questionQueryService, mockExamMapper,
                mock(SysCoachMapper.class), mock(SysStudentMapper.class),
                new ObjectMapper(), Clock.fixed(Instant.parse("2027-01-02T05:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void hydratesLegacySeedRecordsAndMapsToResultVo() {
        BizMockExam legacy = new BizMockExam();
        legacy.setId(77L);
        legacy.setSubject(1);
        legacy.setScore(92);
        legacy.setTotalCount(1);
        legacy.setCorrectCount(1);
        legacy.setDetailJson("[{\"qid\":101,\"answer\":\"A\",\"right\":true}]");

        BizQuestion q = new BizQuestion();
        q.setId(101L);
        q.setTitle("补全题干");
        q.setAnswer("A");
        q.setAnalysis("补全解析");
        q.setChapter("安全法规");
        when(questionQueryService.mapByIds(any())).thenReturn(Map.of(101L, q));

        hydrator.hydrateRecordDetails(List.of(legacy));
        var vo = hydrator.toResultVo(legacy);
        assertThat(vo.getPassed()).isTrue();
        assertThat(vo.getDetails()).hasSize(1);
        assertThat(vo.getDetails().get(0).getQuestionId()).isEqualTo(101L);
        assertThat(vo.getDetails().get(0).getTitle()).isEqualTo("补全题干");
        assertThat(vo.getDetails().get(0).getCorrectAnswer()).isEqualTo("A");
        assertThat(vo.getDetails().get(0).getCorrect()).isTrue();
    }

    @Test
    void enforcesOwnershipOnLoadOwnedExamAndRejectsAdminPageRecords() {
        BizMockExam other = new BizMockExam();
        other.setId(10L);
        other.setUserId(999L);
        when(mockExamMapper.selectById(10L)).thenReturn(other);

        assertThatThrownBy(() -> hydrator.loadOwnedExam(501L, 10L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("EXAM_FORBIDDEN");

        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        assertThatThrownBy(() -> hydrator.pageRecords(admin, 1, 10, 1))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无权查看考试记录");
    }
}
