package com.jiakao.ydt.opsbrief;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.jiakao.ydt.dto.AiReviewTrendVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.feedback.entity.BizPlatformFeedback;
import com.jiakao.ydt.feedback.mapper.BizPlatformFeedbackMapper;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.opsbrief.dto.OpsBriefRequest;
import com.jiakao.ydt.opsbrief.dto.OpsBriefVO;
import com.jiakao.ydt.opsbrief.service.OpsBriefFactCollector;
import com.jiakao.ydt.reviewinsight.dto.InsightTagVO;
import com.jiakao.ydt.reviewinsight.dto.ReviewInsightVO;
import com.jiakao.ydt.reviewinsight.service.ReviewInsightService;
import com.jiakao.ydt.service.ReviewTrendService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OpsBriefFactCollectorTest {

    private BizEnrollmentMapper enrollmentMapper;
    private BizAppointmentMapper appointmentMapper;
    private BizTrainingMapper trainingMapper;
    private BizExamRegistrationMapper examRegistrationMapper;
    private BizMockExamMapper mockExamMapper;
    private SysStudentMapper studentMapper;
    private SysSchoolMapper schoolMapper;
    private SysUserMapper userMapper;
    private BizPlatformFeedbackMapper feedbackMapper;
    private BizQuestionMapper questionMapper;
    private ReviewTrendService reviewTrendService;
    private ReviewInsightService reviewInsightService;
    private OpsBriefFactCollector collector;

    @BeforeAll
    static void initMybatisLambdaCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, BizEnrollment.class);
        TableInfoHelper.initTableInfo(assistant, BizAppointment.class);
        TableInfoHelper.initTableInfo(assistant, BizTraining.class);
        TableInfoHelper.initTableInfo(assistant, BizExamRegistration.class);
        TableInfoHelper.initTableInfo(assistant, BizMockExam.class);
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, BizPlatformFeedback.class);
        TableInfoHelper.initTableInfo(assistant, BizQuestion.class);
    }

    @BeforeEach
    void setUp() {
        enrollmentMapper = mock(BizEnrollmentMapper.class);
        appointmentMapper = mock(BizAppointmentMapper.class);
        trainingMapper = mock(BizTrainingMapper.class);
        examRegistrationMapper = mock(BizExamRegistrationMapper.class);
        mockExamMapper = mock(BizMockExamMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        userMapper = mock(SysUserMapper.class);
        feedbackMapper = mock(BizPlatformFeedbackMapper.class);
        questionMapper = mock(BizQuestionMapper.class);
        reviewTrendService = mock(ReviewTrendService.class);
        reviewInsightService = mock(ReviewInsightService.class);
        collector = new OpsBriefFactCollector(
                enrollmentMapper, appointmentMapper, trainingMapper, examRegistrationMapper,
                mockExamMapper, studentMapper, schoolMapper, userMapper, feedbackMapper,
                questionMapper, reviewTrendService, reviewInsightService);

        when(reviewTrendService.buildScopedTrend(any(), anyString(), anyString(), anyInt(), any()))
                .thenReturn(AiReviewTrendVO.empty("测试", 7));
    }

    @Test
    void schoolScopeProducesF1ToF6ShortCircuitsEmptyStudentsAndBatchesOver500Users() {
        when(enrollmentMapper.selectList(any())).thenReturn(List.of());
        when(appointmentMapper.selectList(any())).thenReturn(List.of());
        when(trainingMapper.selectList(any())).thenReturn(List.of());
        when(examRegistrationMapper.selectList(any())).thenReturn(List.of());
        when(studentMapper.selectList(any())).thenReturn(List.of());
        when(reviewInsightService.getPublicBatch("SCHOOL", List.of(5L))).thenReturn(Map.of(
                5L, new ReviewInsightVO("SCHOOL", 5L, "READY", 4, 3, 4.65, "口碑优良",
                        List.of(), List.of(new InsightTagVO("耐心细致", 3)), List.of(), false, LocalDateTime.now())));

        LocalDateTime now = LocalDateTime.of(2026, 12, 26, 15, 0);
        OpsBriefFactCollector.CollectedLedger emptyStudentLedger = collector.collect(
                OpsBriefVO.SCOPE_SCHOOL, 5L, "蓝天驾校", OpsBriefRequest.PERIOD_WEEKLY, now);

        assertThat(emptyStudentLedger.startDate()).isEqualTo(LocalDate.of(2026, 12, 20));
        assertThat(emptyStudentLedger.endDate()).isEqualTo(LocalDate.of(2026, 12, 26));
        assertThat(emptyStudentLedger.facts()).extracting(OpsBriefVO.BriefFactItem::factId)
                .containsExactly("F1", "F2", "F3", "F4", "F5", "F6");
        assertThat(emptyStudentLedger.facts().get(3).detail()).contains("暂无成绩");
        verify(mockExamMapper, never()).selectList(any());
        verify(reviewInsightService, never()).getPlatformInsightReadOnly();

        // Now simulate 505 students -> 2 batches per period * 2 periods = 4 queries
        List<SysStudent> manyStudents = new ArrayList<>(505);
        for (long i = 1; i <= 505; i++) {
            SysStudent s = new SysStudent();
            s.setUserId(i);
            manyStudents.add(s);
        }
        when(studentMapper.selectList(any())).thenReturn(manyStudents);
        BizMockExam exam = new BizMockExam();
        exam.setScore(94);
        when(mockExamMapper.selectList(any())).thenReturn(List.of(exam));

        OpsBriefFactCollector.CollectedLedger batchedLedger = collector.collect(
                OpsBriefVO.SCOPE_SCHOOL, 5L, "蓝天驾校", OpsBriefRequest.PERIOD_MONTHLY, now);
        assertThat(batchedLedger.periodDays()).isEqualTo(30);
        verify(mockExamMapper, times(4)).selectList(any());
    }

    @Test
    void adminScopeProducesF1ToF9UsesReadOnlyPlatformInsightAndHandlesLegacyFeedbackUrgency() {
        BizEnrollment en = new BizEnrollment();
        en.setStatus("PENDING");
        when(enrollmentMapper.selectList(any())).thenReturn(List.of(en));

        BizAppointment ap = new BizAppointment();
        ap.setStatus("COMPLETED");
        when(appointmentMapper.selectList(any())).thenReturn(List.of(ap));

        BizTraining tr = new BizTraining();
        tr.setDurationHours(new BigDecimal("2.50"));
        tr.setScore(5);
        when(trainingMapper.selectList(any())).thenReturn(List.of(tr));

        BizExamRegistration reg = new BizExamRegistration();
        reg.setStatus("PASSED");
        when(examRegistrationMapper.selectList(any())).thenReturn(List.of(reg));

        when(mockExamMapper.selectList(any())).thenReturn(List.of());
        when(schoolMapper.selectCount(any())).thenReturn(12L);
        when(userMapper.selectCount(any())).thenReturn(200L, 15L, 10L);
        when(feedbackMapper.selectCount(any())).thenReturn(5L, 2L);

        BizPlatformFeedback legacyUrgent = new BizPlatformFeedback();
        legacyUrgent.setStatus("SUBMITTED");
        legacyUrgent.setUrgency("URGENT");
        legacyUrgent.setAiUrgency(null); // historical pre-V20261228 row
        BizPlatformFeedback triagedHigh = new BizPlatformFeedback();
        triagedHigh.setStatus("IN_PROGRESS");
        triagedHigh.setUrgency("NORMAL");
        triagedHigh.setAiUrgency("HIGH");
        when(feedbackMapper.selectList(any())).thenReturn(List.of(legacyUrgent, triagedHigh));

        BizQuestion qMissing = new BizQuestion();
        qMissing.setId(1L);
        qMissing.setAnalysis("太短");
        BizQuestion qOk = new BizQuestion();
        qOk.setId(2L);
        qOk.setAnalysis("这是一段长度超过十个字符的完整交规解析说明");
        when(questionMapper.selectList(any())).thenReturn(List.of(qMissing, qOk));

        when(reviewInsightService.getPlatformInsightReadOnly()).thenReturn(
                new ReviewInsightVO("PLATFORM", 0L, "READY", 20, 15, 4.55, "平台整体口碑稳定",
                        List.of(), List.of(new InsightTagVO("透明收费", 8)), List.of(new InsightTagVO("约车紧张", 2)),
                        false, LocalDateTime.now()));

        OpsBriefFactCollector.CollectedLedger ledger = collector.collect(
                OpsBriefVO.SCOPE_ADMIN, null, "全平台", OpsBriefRequest.PERIOD_WEEKLY,
                LocalDateTime.of(2026, 12, 26, 15, 0));

        assertThat(ledger.facts()).extracting(OpsBriefVO.BriefFactItem::factId)
                .containsExactly("F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9");
        assertThat(ledger.facts().get(7).detail()).contains("高危/紧急 2 条");
        assertThat(ledger.facts().get(8).detail()).contains("缺失/过短解析 1 题");
        assertThat(ledger.reviewTags().pros()).containsExactly("透明收费");
        verify(reviewInsightService, times(1)).getPlatformInsightReadOnly();
        verify(reviewTrendService, times(2)).buildScopedTrend(isNull(), eq("全平台"), eq(""), eq(7), any());
    }

    @Test
    void adminFallsBackToCurTrendReviewTagsWhenPlatformInsightIsDisabledOrEmptyWithReviews() {
        when(enrollmentMapper.selectList(any())).thenReturn(List.of());
        when(appointmentMapper.selectList(any())).thenReturn(List.of());
        when(trainingMapper.selectList(any())).thenReturn(List.of());
        when(examRegistrationMapper.selectList(any())).thenReturn(List.of());
        when(mockExamMapper.selectList(any())).thenReturn(List.of());
        when(schoolMapper.selectCount(any())).thenReturn(1L);
        when(userMapper.selectCount(any())).thenReturn(10L);
        when(feedbackMapper.selectCount(any())).thenReturn(0L);
        when(feedbackMapper.selectList(any())).thenReturn(List.of());
        when(questionMapper.selectList(any())).thenReturn(List.of());

        AiReviewTrendVO curTrend = new AiReviewTrendVO(
                AiReviewTrendVO.TYPE_REVIEW_TREND, "近 7 天学员评价趋势", "全平台", 7,
                6L, 4.6, 4.4, 100.0, 0L, AiReviewTrendVO.defaultEmptyStars(), List.of());
        when(reviewTrendService.buildScopedTrend(isNull(), eq("全平台"), eq(""), eq(7), any()))
                .thenReturn(curTrend, AiReviewTrendVO.empty("全平台", 7));
        when(reviewInsightService.getPlatformInsightReadOnly()).thenReturn(
                new ReviewInsightVO("PLATFORM", 0L, ReviewInsightVO.STATUS_EMPTY, 0, 0, 0.0, "",
                        List.of(), List.of(), List.of(), false, null));

        OpsBriefFactCollector.CollectedLedger ledger = collector.collect(
                OpsBriefVO.SCOPE_ADMIN, null, "全平台", OpsBriefRequest.PERIOD_WEEKLY,
                LocalDateTime.of(2026, 12, 26, 15, 0));

        assertThat(ledger.reviewTags().reviewCount()).isEqualTo(6);
        assertThat(ledger.reviewTags().avgStars()).isEqualTo(4.5);
    }
}
