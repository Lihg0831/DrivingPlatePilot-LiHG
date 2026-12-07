package com.jiakao.ydt.agent.role.facts;

import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizWrongBook;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.service.QuestionQueryService;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * SPEC-02A FR-2A-03 / AC-2A-03:
 * Verifies chapter name normalization (trim/invisible chars/aliases/dirty English & numeric filtering)
 * both standalone and wired through WrongBookTool & MockExamStatsTool.
 */
class ChapterNameNormalizerTest {

    @Test
    void normalizesAliasesTrimsInvisibleCharsAndDropsDirtyInternalValues() {
        assertThat(ChapterNameNormalizer.normalize("  高速 \u200B")).isEqualTo("高速公路");
        assertThat(ChapterNameNormalizer.normalize("\u3000高速路\u3000")).isEqualTo("高速公路");
        assertThat(ChapterNameNormalizer.normalize("高速公路")).isEqualTo("高速公路");
        assertThat(ChapterNameNormalizer.normalize(" 交通标志\uFEFF ")).isEqualTo("交通标志");

        // Dirty internal / English / pure numeric values -> null
        assertThat(ChapterNameNormalizer.normalize("subject")).isNull();
        assertThat(ChapterNameNormalizer.normalize("chapter")).isNull();
        assertThat(ChapterNameNormalizer.normalize("q_type")).isNull();
        assertThat(ChapterNameNormalizer.normalize("8")).isNull();
        assertThat(ChapterNameNormalizer.normalize("   ")).isNull();
        assertThat(ChapterNameNormalizer.normalize(null)).isNull();
    }

    @Test
    void wrongBookAndMockExamToolsMergeAliasesAndFilterDirtyChapters() {
        BizWrongBookMapper wbMapper = mock(BizWrongBookMapper.class);
        BizMockExamMapper examMapper = mock(BizMockExamMapper.class);
        QuestionQueryService qService = mock(QuestionQueryService.class);

        LocalDateTime recent = LocalDateTime.now().minusDays(2);
        BizWrongBook wb1 = wrongBook(501L, 1L, 3, recent);
        BizWrongBook wb2 = wrongBook(501L, 2L, 2, recent);
        BizWrongBook wb3 = wrongBook(501L, 3L, 1, recent);
        when(wbMapper.selectList(any())).thenReturn(List.of(wb1, wb2, wb3));

        BizQuestion q1 = question(1L, 1, " 高速 ");
        BizQuestion q2 = question(2L, 1, "高速公路");
        BizQuestion q3 = question(3L, 1, "subject");
        when(qService.mapByIds(any())).thenReturn(Map.of(1L, q1, 2L, q2, 3L, q3));

        com.jiakao.ydt.security.SecurityUser studentUser =
                new com.jiakao.ydt.security.SecurityUser(501L, "student_501", "", "STUDENT", 1L, true);
        DrivingAgentToolContext ctx = new DrivingAgentToolContext(
                studentUser, new DrivingAgentRequest(1, 30, "交通规则", 3), Map.of());

        WrongBookTool.Result wbResult = new WrongBookTool(wbMapper, qService).execute(ctx);
        assertThat(wbResult.chapterCounts()).containsOnlyKeys("高速公路");
        assertThat(wbResult.chapterCounts().get("高速公路")).isEqualTo(2);

        BizMockExam exam = new BizMockExam();
        exam.setUserId(501L);
        exam.setSubject(1);
        exam.setScore(80);
        exam.setCreateTime(recent);
        exam.setDetailJson("[{\"questionId\":1,\"correct\":false},{\"questionId\":2,\"correct\":false},{\"questionId\":3,\"correct\":false}]");
        when(examMapper.selectList(any())).thenReturn(List.of(exam));

        MockExamStatsTool.Stats stats = new MockExamStatsTool(examMapper, qService).execute(ctx);
        assertThat(stats.weakChapters()).containsExactly("高速公路");
    }

    private BizWrongBook wrongBook(Long userId, Long qId, int times, LocalDateTime at) {
        BizWrongBook wb = new BizWrongBook();
        wb.setUserId(userId);
        wb.setQuestionId(qId);
        wb.setWrongTimes(times);
        wb.setLastWrongAt(at);
        return wb;
    }

    private BizQuestion question(Long id, int subject, String chapter) {
        BizQuestion q = new BizQuestion();
        q.setId(id);
        q.setSubject(subject);
        q.setQType(1);
        q.setTitle("题干" + id);
        q.setChapter(chapter);
        return q;
    }
}
