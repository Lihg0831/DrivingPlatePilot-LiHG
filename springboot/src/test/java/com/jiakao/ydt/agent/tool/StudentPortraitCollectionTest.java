package com.jiakao.ydt.agent.tool;

import com.jiakao.ydt.agent.graph.l2.DeterministicFactCollector;
import com.jiakao.ydt.agent.graph.l2.DeterministicFactSnapshot;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.DrivingAgentStep;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.scope.StudentAgentScopeResolver;
import com.jiakao.ydt.ai.AiRoleContextService;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizExamVenue;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizQuestionAction;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.BizWrongBook;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizQuestionActionMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.QuestionQueryService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StudentPortraitCollectionTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-12-19T02:00:00Z"), ZONE);
    private static final LocalDate FIXED_TODAY = LocalDate.of(2026, 12, 19);
    private static final LocalDateTime FIXED_NOW = LocalDateTime.of(2026, 12, 19, 10, 0);

    // ------------------------------------------------------------------
    // 1. MockExamStatsTool extensions
    // ------------------------------------------------------------------

    @Test
    void mockExamStatsComputesPaceExtremesStreakAndExamPoints() {
        BizMockExamMapper examMapper = mock(BizMockExamMapper.class);
        QuestionQueryService questionQueryService = mock(QuestionQueryService.class);
        when(questionQueryService.mapByIds(any())).thenReturn(Map.of());

        List<BizMockExam> rows = new ArrayList<>();
        LocalDateTime base = LocalDateTime.now().minusDays(15);
        // 12 exams: 11 scored + 1 null-score (null-score skipped in points/scores)
        // First 2 scored are short quizzes (<50 questions) and 1 invalid duration
        rows.add(mockExam(501L, 1, 70, 20, 400, base));                 // 20s/q (short)
        rows.add(mockExam(501L, 1, 80, 50, 0, base.plusDays(1)));       // invalid duration -> ignored in pace
        rows.add(mockExam(501L, 1, 85, 50, 1000, base.plusDays(2)));    // full exam
        rows.add(mockExam(501L, 1, 90, 50, 900, base.plusDays(3)));     // full exam
        rows.add(mockExam(501L, 1, 92, 100, 1800, base.plusDays(4)));   // full exam
        rows.add(mockExam(501L, 1, 60, 50, null, base.plusDays(5)));    // null duration -> ignored in pace
        rows.add(mockExam(501L, 1, 95, 50, 800, base.plusDays(6)));     // full exam
        rows.add(mockExam(501L, 1, 88, 50, 1100, base.plusDays(7)));    // full exam
        rows.add(mockExam(501L, 1, 91, 50, 900, base.plusDays(8)));     // full exam (streak 1)
        rows.add(mockExam(501L, 1, 96, 50, 850, base.plusDays(9)));     // full exam (streak 2)
        rows.add(mockExam(501L, 1, 90, 50, 950, base.plusDays(10)));    // full exam (streak 3)
        rows.add(mockExam(501L, 1, null, 20, 200, base.plusDays(11)));  // null score (counted in pace)
        when(examMapper.selectList(any())).thenReturn(rows);

        MockExamStatsTool tool = new MockExamStatsTool(examMapper, questionQueryService);
        MockExamStatsTool.Stats stats = tool.execute(studentCtx(501L, 1, 30));

        // sumDuration = 400+1000+900+1800+800+1100+900+850+950+200 = 8900
        // sumTotalCount = 20+50+50+100+50+50+50+50+50+20 = 490 -> 8900/490 = 18.163 -> 18
        assertThat(stats.averageSecondsPerQuestion()).isEqualTo(18);
        // full exams (>=50 && dur>0): 1000,900,1800,800,1100,900,850,950 => sum=8300 / 8 = 1037.5 -> 1038
        assertThat(stats.fullExamAverageDurationSec()).isEqualTo(1038);
        assertThat(stats.highestScore()).isEqualTo(96);
        assertThat(stats.lowestScore()).isEqualTo(60);
        assertThat(stats.recentPassStreak()).isEqualTo(3);
        assertThat(stats.recentExamPoints()).hasSize(10);
        assertThat(stats.recentExamPoints().get(0).score()).isEqualTo(80);
        assertThat(stats.recentExamPoints().get(0).date()).isEqualTo(base.plusDays(1).toLocalDate());
        assertThat(stats.recentExamPoints().get(9).score()).isEqualTo(90);
        assertThat(stats.recentExamPoints().get(9).totalCount()).isEqualTo(50);
        assertThat(stats.recentExamPoints().get(9).durationSec()).isEqualTo(950);
    }

    @Test
    void mockExamStatsReturnsNullMetricsWhenEmptyAndKeepsTenArgCompatConstructor() {
        BizMockExamMapper examMapper = mock(BizMockExamMapper.class);
        QuestionQueryService questionQueryService = mock(QuestionQueryService.class);
        when(examMapper.selectList(any())).thenReturn(List.of());

        MockExamStatsTool tool = new MockExamStatsTool(examMapper, questionQueryService);
        MockExamStatsTool.Stats empty = tool.execute(studentCtx(501L, 4, 30));

        assertThat(empty.hasHistory()).isFalse();
        assertThat(empty.averageSecondsPerQuestion()).isNull();
        assertThat(empty.fullExamAverageDurationSec()).isNull();
        assertThat(empty.highestScore()).isNull();
        assertThat(empty.lowestScore()).isNull();
        assertThat(empty.recentPassStreak()).isZero();
        assertThat(empty.recentExamPoints()).isEmpty();

        MockExamStatsTool.Stats compat = new MockExamStatsTool.Stats(
                1, 1, 80.0, 80, 0.0, List.of(80), "数据不足", List.of(), List.of(), List.of());
        assertThat(compat.averageSecondsPerQuestion()).isNull();
        assertThat(compat.fullExamAverageDurationSec()).isNull();
        assertThat(compat.highestScore()).isNull();
        assertThat(compat.lowestScore()).isNull();
        assertThat(compat.recentPassStreak()).isZero();
        assertThat(compat.recentExamPoints()).isEmpty();
    }

    // ------------------------------------------------------------------
    // 2. WrongBookTool extensions
    // ------------------------------------------------------------------

    @Test
    void wrongBookComputesStubbornCountsOrderedUnmodifiableAndLatestWrongAt() {
        BizWrongBookMapper wrongMapper = mock(BizWrongBookMapper.class);
        QuestionQueryService questionQueryService = mock(QuestionQueryService.class);

        LocalDateTime t1 = LocalDateTime.now().minusDays(5);
        LocalDateTime t2 = LocalDateTime.now().minusDays(2);
        LocalDateTime t3 = LocalDateTime.now().minusDays(1);
        when(wrongMapper.selectList(any())).thenReturn(List.of(
                wrongRow(501L, 1L, 3, t1),
                wrongRow(501L, 2L, 2, t3),
                wrongRow(501L, 3L, 2, t2),
                wrongRow(501L, 4L, 1, LocalDateTime.now().minusHours(2)) // not stubborn, but latest
        ));
        when(questionQueryService.mapByIds(any())).thenReturn(Map.of(
                1L, question(1L, 1, "高速", 1),
                2L, question(2L, 1, "交通标志", 1),
                3L, question(3L, 1, "高速路", 2),
                4L, question(4L, 1, "灯光使用", 1)
        ));

        WrongBookTool tool = new WrongBookTool(wrongMapper, questionQueryService);
        WrongBookTool.Result result = tool.execute(studentCtx(501L, 1, 30));

        assertThat(result.stubbornQuestionCount()).isEqualTo(3);
        assertThat(new ArrayList<>(result.stubbornChapterCounts().entrySet()))
                .containsExactly(
                        Map.entry("高速公路", 2),
                        Map.entry("交通标志", 1));
        assertThatThrownBy(() -> result.stubbornChapterCounts().put("新章节", 1))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(result.latestWrongAt()).isAfter(t3);

        WrongBookTool.Result compat = new WrongBookTool.Result(1, 0, 0, List.of(), Map.of(), Map.of());
        assertThat(compat.stubbornQuestionCount()).isZero();
        assertThat(compat.stubbornChapterCounts()).isEmpty();
        assertThat(compat.latestWrongAt()).isNull();
    }

    @Test
    void wrongBookPreservesDescendingOrderForChapterAndTypeCountsAndStaysUnmodifiable() {
        BizWrongBookMapper wrongMapper = mock(BizWrongBookMapper.class);
        QuestionQueryService questionQueryService = mock(QuestionQueryService.class);

        String[] chapters = {"让行规则", "灯光使用", "高速公路", "交通标志", "扣分罚款", "安全距离"};
        List<BizWrongBook> rows = new ArrayList<>();
        Map<Long, BizQuestion> questions = new LinkedHashMap<>();
        long qId = 1L;
        for (int idx = 0; idx < chapters.length; idx++) {
            int count = chapters.length - idx; // 6, 5, 4, 3, 2, 1
            int qType = idx < 2 ? 1 : (idx < 4 ? 3 : 2); // 11 单选(1), 7 多选(3), 3 判断(2)
            for (int c = 0; c < count; c++) {
                rows.add(wrongRow(501L, qId, 1, LocalDateTime.now().minusHours(qId)));
                questions.put(qId, question(qId, 1, chapters[idx], qType));
                qId++;
            }
        }
        when(wrongMapper.selectList(any())).thenReturn(rows);
        when(questionQueryService.mapByIds(any())).thenReturn(questions);

        WrongBookTool tool = new WrongBookTool(wrongMapper, questionQueryService);
        WrongBookTool.Result result = tool.execute(studentCtx(501L, 1, 30));

        assertThat(new ArrayList<>(result.chapterCounts().entrySet()))
                .containsExactly(
                        Map.entry("让行规则", 6),
                        Map.entry("灯光使用", 5),
                        Map.entry("高速公路", 4),
                        Map.entry("交通标志", 3),
                        Map.entry("扣分罚款", 2),
                        Map.entry("安全距离", 1));
        assertThat(new ArrayList<>(result.typeCounts().entrySet()))
                .containsExactly(
                        Map.entry("单选题", 11),
                        Map.entry("多选题", 7),
                        Map.entry("判断题", 3));
        assertThatThrownBy(() -> result.chapterCounts().put("新章节", 1))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.typeCounts().put("新题型", 1))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    // ------------------------------------------------------------------
    // 3. AiRoleContextService & StudentProfileTool summary
    // ------------------------------------------------------------------

    @Test
    void studentProfileSummarySupportsEnrolledAndUnenrolledStudents() {
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        AiRoleContextService contextService = new AiRoleContextService(
                studentMapper, schoolMapper, coachMapper, userMapper, null, null, null);
        StudentProfileTool tool = new StudentProfileTool(contextService);

        LocalDate enrollDate = LocalDate.of(2026, 9, 1);
        SysStudent enrolled = new SysStudent();
        enrolled.setId(10L);
        enrolled.setUserId(501L);
        enrolled.setSchoolId(20L);
        enrolled.setCoachId(30L);
        enrolled.setLearningStage(2);
        enrolled.setEnrollDate(enrollDate);

        SysSchool school = new SysSchool();
        school.setId(20L);
        school.setName("平安驾校");
        school.setCity("武汉");
        school.setStatus(1);

        SysCoach coach = new SysCoach();
        coach.setId(30L);
        coach.setUserId(701L);
        coach.setSchoolId(20L);
        coach.setSpecialty("科目二");

        SysUser coachUser = new SysUser();
        coachUser.setId(701L);
        coachUser.setNickname("王教练");
        SysUser studentUser = new SysUser();
        studentUser.setId(501L);
        studentUser.setNickname("小陈");

        when(studentMapper.selectOne(any())).thenReturn(enrolled);
        when(schoolMapper.selectById(20L)).thenReturn(school);
        when(coachMapper.selectById(30L)).thenReturn(coach);
        when(userMapper.selectById(701L)).thenReturn(coachUser);
        when(userMapper.selectById(501L)).thenReturn(studentUser);

        StudentProfileTool.Result enrolledResult = tool.execute(studentCtx(501L, 1, 30));
        assertThat(enrolledResult.available()).isTrue();
        assertThat(enrolledResult.displayName()).isEqualTo("小陈");
        assertThat(enrolledResult.learningStage()).isEqualTo(2);
        assertThat(enrolledResult.enrolled()).isTrue();
        assertThat(enrolledResult.enrollDate()).isEqualTo(enrollDate);
        assertThat(enrolledResult.schoolName()).isEqualTo("平安驾校");
        assertThat(enrolledResult.coachName()).isEqualTo("王教练");

        // Unenrolled student (schoolId == null) still exposes learningStage/enrollDate/enrolled=false
        SysStudent unenrolled = new SysStudent();
        unenrolled.setId(11L);
        unenrolled.setUserId(502L);
        unenrolled.setSchoolId(null);
        unenrolled.setLearningStage(1);
        unenrolled.setEnrollDate(LocalDate.of(2026, 12, 1));
        when(studentMapper.selectOne(any())).thenReturn(unenrolled);

        AiRoleContextService.RoleContext unenrolledCtx = contextService.resolveProfile(
                new SecurityUser(502L, "newbie", "", "STUDENT", null, true));
        assertThat(unenrolledCtx.privateDataAvailable()).isFalse();
        assertThat(unenrolledCtx.content()).contains("当前学员尚未报名驾校");
        assertThat(unenrolledCtx.studentSummary()).isNotNull();
        assertThat(unenrolledCtx.studentSummary().enrolled()).isFalse();
        assertThat(unenrolledCtx.studentSummary().learningStage()).isEqualTo(1);
        assertThat(unenrolledCtx.studentSummary().enrollDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(unenrolledCtx.studentSummary().schoolName()).isEmpty();
        assertThat(unenrolledCtx.studentSummary().coachName()).isEmpty();

        StudentProfileTool.Result unenrolledResult = tool.execute(studentCtx(502L, 1, 30));
        assertThat(unenrolledResult.available()).isFalse();
        assertThat(unenrolledResult.enrolled()).isFalse();
        assertThat(unenrolledResult.learningStage()).isEqualTo(1);

        // Compatibility constructors
        StudentProfileTool.Result compat2 = new StudentProfileTool.Result(true, "内容");
        StudentProfileTool.Result compat3 = new StudentProfileTool.Result(true, "内容", "学员甲");
        assertThat(compat2.enrolled()).isFalse();
        assertThat(compat2.learningStage()).isNull();
        assertThat(compat3.schoolName()).isEmpty();
        assertThat(compat3.coachName()).isEmpty();
        AiRoleContextService.RoleContext roleCompat4 = new AiRoleContextService.RoleContext("STUDENT", false, "", true);
        AiRoleContextService.RoleContext roleCompat5 = new AiRoleContextService.RoleContext("STUDENT", false, "", true, "甲");
        assertThat(roleCompat4.studentSummary()).isNull();
        assertThat(roleCompat5.studentSummary()).isNull();
    }

    // ------------------------------------------------------------------
    // 4. StudentQuestionActionTool
    // ------------------------------------------------------------------

    @Test
    void questionActionToolFiltersUserSubjectNormalizesAndCapsTopEight() {
        BizQuestionActionMapper actionMapper = mock(BizQuestionActionMapper.class);
        QuestionQueryService questionQueryService = mock(QuestionQueryService.class);

        List<BizQuestionAction> actionRows = new ArrayList<>();
        Map<Long, BizQuestion> questionMap = new LinkedHashMap<>();
        long qId = 1;
        // Create 10 distinct chapters for marked questions (chapter 0 has 3 items, chapter 1 has 2, rest 1)
        String[] chapterNames = {
                "高速", "章节乙", "章节丙", "章节丁", "章节戊",
                "章节己", "章节庚", "章节辛", "章节壬", "章节癸"
        };
        for (int ch = 0; ch < chapterNames.length; ch++) {
            int repeats = ch == 0 ? 3 : (ch == 1 ? 2 : 1);
            String chapterName = chapterNames[ch];
            for (int r = 0; r < repeats; r++) {
                actionRows.add(actionRow(501L, qId, r == 0 && ch < 3, true));
                questionMap.put(qId, question(qId, 1, chapterName, 1));
                qId++;
            }
        }
        // Dirty chapter ignored in map, still counted in markedCount
        actionRows.add(actionRow(501L, qId, false, true));
        questionMap.put(qId, question(qId, 1, "unknown", 1));
        qId++;
        // Other user row must be defensively filtered out
        actionRows.add(actionRow(999L, qId, true, true));
        questionMap.put(qId, question(qId, 1, "其他学员章节", 1));
        qId++;
        // Other subject row must be filtered out
        actionRows.add(actionRow(501L, qId, true, true));
        questionMap.put(qId, question(qId, 4, "科四章节", 2));
        qId++;
        // Unchecked row must be filtered out
        actionRows.add(actionRow(501L, qId, false, false));
        questionMap.put(qId, question(qId, 1, "未标记", 1));

        when(actionMapper.selectList(any())).thenReturn(actionRows);
        when(questionQueryService.mapByIds(any())).thenReturn(questionMap);

        StudentQuestionActionTool tool = new StudentQuestionActionTool(actionMapper, questionQueryService);
        StudentQuestionActionTool.Result result = tool.execute(studentCtx(501L, 1, 30));

        assertThat(result.subject()).isEqualTo(1);
        assertThat(result.favoriteCount()).isEqualTo(3);
        assertThat(result.markedCount()).isEqualTo(14); // 3+2+8+1(dirty)
        assertThat(result.markedChapterCounts()).hasSize(8);
        assertThat(new ArrayList<>(result.markedChapterCounts().entrySet()).get(0))
                .isEqualTo(Map.entry("高速公路", 3));
        assertThat(new ArrayList<>(result.markedChapterCounts().entrySet()).get(1))
                .isEqualTo(Map.entry("章节乙", 2));
        // Verify deterministic key-ascending tie-break among count==1 entries
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(result.markedChapterCounts().entrySet());
        List<String> tiedKeys = entries.subList(2, 8).stream().map(Map.Entry::getKey).toList();
        assertThat(tiedKeys).isSorted();
        assertThat(result.favoriteChapterCounts()).hasSize(3);
        assertThatThrownBy(() -> result.markedChapterCounts().put("x", 1))
                .isInstanceOf(UnsupportedOperationException.class);

        // Empty result skips mapByIds and returns zeros
        BizQuestionActionMapper emptyMapper = mock(BizQuestionActionMapper.class);
        QuestionQueryService emptyQs = mock(QuestionQueryService.class);
        when(emptyMapper.selectList(any())).thenReturn(List.of());
        StudentQuestionActionTool emptyTool = new StudentQuestionActionTool(emptyMapper, emptyQs);
        StudentQuestionActionTool.Result empty = emptyTool.execute(studentCtx(501L, 4, 30));
        assertThat(empty.favoriteCount()).isZero();
        assertThat(empty.markedCount()).isZero();
        assertThat(empty.markedChapterCounts()).isEmpty();
        assertThat(empty.favoriteChapterCounts()).isEmpty();
        verify(emptyQs, never()).mapByIds(any());

        // Rejects non-STUDENT and invalid subject
        DrivingAgentToolContext coachCtx = new DrivingAgentToolContext(
                new SecurityUser(701L, "coach", "", "COACH", 1L, true),
                new DrivingAgentRequest(1, 30, "test", 3), Map.of());
        assertThatThrownBy(() -> tool.execute(coachCtx)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> tool.execute(studentCtx(501L, 2, 30))).isInstanceOf(BusinessException.class);
    }

    // ------------------------------------------------------------------
    // 5. StudentProgressContextTool
    // ------------------------------------------------------------------

    @Test
    void progressContextToolFollowsRealStatusMachineAndStudentBoundary() {
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        BizExamRegistrationMapper regMapper = mock(BizExamRegistrationMapper.class);
        BizExamVenueMapper venueMapper = mock(BizExamVenueMapper.class);
        BizAppointmentMapper appointmentMapper = mock(BizAppointmentMapper.class);
        BizTrainingMapper trainingMapper = mock(BizTrainingMapper.class);

        SysStudent student = new SysStudent();
        student.setId(88L);
        student.setUserId(501L);
        when(studentMapper.selectOne(any())).thenReturn(student);

        BizExamRegistration pastApproved = reg(88L, "SUBJECT1", FIXED_TODAY.minusDays(2), "APPROVED", 1L);
        BizExamRegistration submittedEarlier = reg(88L, "1", FIXED_TODAY.plusDays(3), "SUBMITTED", 2L);
        BizExamRegistration approvedLater = reg(88L, "科目一", FIXED_TODAY.plusDays(7), "APPROVED", 3L);
        BizExamRegistration approvedLatest = reg(88L, "SUBJECT1", FIXED_TODAY.plusDays(12), "APPROVED", 4L);
        BizExamRegistration rejected1 = reg(88L, "SUBJECT1", FIXED_TODAY.minusDays(20), "REJECTED", 1L);
        BizExamRegistration rejectedOtherSubj = reg(88L, "SUBJECT4", FIXED_TODAY.minusDays(10), "REJECTED", 1L);
        BizExamRegistration passed3 = reg(88L, "SUBJECT3", FIXED_TODAY.minusDays(5), "PASSED", 1L);
        BizExamRegistration passed1 = reg(88L, "科目一", FIXED_TODAY.minusDays(30), "PASSED", 1L);
        BizExamRegistration passed1Dup = reg(88L, "1", FIXED_TODAY.minusDays(29), "PASSED", 1L);
        BizExamRegistration otherStudent = reg(999L, "SUBJECT1", FIXED_TODAY.plusDays(1), "APPROVED", 5L);

        when(regMapper.selectList(any())).thenReturn(List.of(
                pastApproved, submittedEarlier, approvedLater, approvedLatest,
                rejected1, rejectedOtherSubj, passed3, passed1, passed1Dup, otherStudent));

        BizExamVenue venue3 = new BizExamVenue();
        venue3.setId(3L);
        venue3.setName("东湖第一考场");
        when(venueMapper.selectById(3L)).thenReturn(venue3);

        BizAppointment pastAppt = appt(88L, FIXED_NOW.minusHours(1), "BOOKED");
        BizAppointment cancelled = appt(88L, FIXED_NOW.plusDays(1), "CANCELLED");
        BizAppointment next1 = appt(88L, FIXED_NOW.plusDays(2), "CHECKED_IN");
        BizAppointment next2 = appt(88L, FIXED_NOW.plusDays(4), "BOOKED");
        BizAppointment otherAppt = appt(999L, FIXED_NOW.plusHours(2), "BOOKED");
        when(appointmentMapper.selectList(any())).thenReturn(List.of(
                pastAppt, cancelled, next2, next1, otherAppt));

        BizTraining oldTr = training(88L, FIXED_TODAY.minusDays(31), new BigDecimal("2.00"));
        BizTraining recent1 = training(88L, FIXED_TODAY.minusDays(10), new BigDecimal("3.50"));
        BizTraining recent2 = training(88L, FIXED_TODAY.minusDays(2), new BigDecimal("6.50"));
        BizTraining recentNullDur = training(88L, FIXED_TODAY.minusDays(1), null);
        BizTraining otherTr = training(999L, FIXED_TODAY.minusDays(1), new BigDecimal("5.00"));
        when(trainingMapper.selectList(any())).thenReturn(List.of(
                oldTr, recent1, recent2, recentNullDur, otherTr));

        StudentProgressContextTool tool = new StudentProgressContextTool(
                studentMapper, regMapper, venueMapper, appointmentMapper, trainingMapper, FIXED_CLOCK);
        StudentProgressContextTool.Result result = tool.execute(studentCtx(501L, 1, 30));

        assertThat(result.upcomingExamDate()).isEqualTo(FIXED_TODAY.plusDays(7));
        assertThat(result.upcomingExamStatus()).isEqualTo("APPROVED");
        assertThat(result.upcomingExamVenueName()).isEqualTo("东湖第一考场");
        assertThat(result.pastRejectedRegistrationCount()).isEqualTo(1);
        assertThat(result.passedSubjects()).containsExactly("科目一", "科目三");
        assertThat(result.upcomingAppointmentCount()).isEqualTo(2);
        assertThat(result.nextAppointmentAt()).isEqualTo(FIXED_NOW.plusDays(2));
        assertThat(result.recentTrainingCount()).isEqualTo(3);
        assertThat(result.recentTrainingHours()).isEqualByComparingTo("10");
        assertThat(result.recentTrainingHours().toString()).isEqualTo("10");

        // Missing student -> empty non-error result
        when(studentMapper.selectOne(any())).thenReturn(null);
        StudentProgressContextTool.Result empty = tool.execute(studentCtx(501L, 1, 30));
        assertThat(empty).isEqualTo(StudentProgressContextTool.Result.empty());
        assertThat(empty.recentTrainingHours()).isEqualTo(BigDecimal.ZERO);

        // Role / subject guards
        DrivingAgentToolContext coachCtx = new DrivingAgentToolContext(
                new SecurityUser(701L, "coach", "", "COACH", 1L, true),
                new DrivingAgentRequest(1, 30, "test", 3), Map.of());
        assertThatThrownBy(() -> tool.execute(coachCtx)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> tool.execute(studentCtx(501L, 3, 30))).isInstanceOf(BusinessException.class);
    }

    // ------------------------------------------------------------------
    // 6. DeterministicFactCollector integration with 5 tools vs legacy 3
    // ------------------------------------------------------------------

    @Test
    void collectorRunsFiveStudentToolsBoundedToTwoAndSkipsUnregisteredOptionalTools() {
        AiAgentProperties props = new AiAgentProperties();
        props.getGraph().setDeterministicFactsConcurrency(2);
        DeterministicFactCollector collector = new DeterministicFactCollector(props, new RoleAgentResultAssembler());
        try {
            SecurityUser student = new SecurityUser(501L, "stu501", "", "STUDENT", 1L, true);
            StudentAgentScopeResolver.StudentScope scope =
                    new StudentAgentScopeResolver.StudentScope(501L, "STUDENT", "本人", 30);
            DrivingAgentToolContext ctx = studentCtx(501L, 1, 30);

            AtomicInteger active = new AtomicInteger();
            AtomicInteger peak = new AtomicInteger();

            DrivingAgentTool profile = stubTool(StudentProfileTool.NAME, active, peak, 30L,
                    new StudentProfileTool.Result(true, "在读", "小王", 2, true, FIXED_TODAY, "驾校A", "李教练"));
            DrivingAgentTool exam = stubTool(MockExamStatsTool.NAME, active, peak, 20L,
                    new MockExamStatsTool.Stats(1, 2, 90.0, 92, 100.0, List.of(88, 92), "上升",
                            List.of(), List.of(), List.of()));
            DrivingAgentTool wrong = stubTool(WrongBookTool.NAME, active, peak, 25L,
                    new WrongBookTool.Result(1, 1, 2, List.of(), Map.of(), Map.of()));
            DrivingAgentTool actions = stubTool(StudentQuestionActionTool.NAME, active, peak, 15L,
                    new StudentQuestionActionTool.Result(1, 3, 5, Map.of("高速公路", 2), Map.of()));
            DrivingAgentTool progress = stubTool(StudentProgressContextTool.NAME, active, peak, 10L,
                    new StudentProgressContextTool.Result(FIXED_TODAY.plusDays(5), "APPROVED", "考场A",
                            0, List.of("科目一"), 1, FIXED_NOW.plusDays(1), 2, new BigDecimal("4")));

            // Full 5-tool registry
            DrivingAgentToolRegistry fullRegistry = new DrivingAgentToolRegistry(
                    List.of(profile, exam, wrong, actions, progress));
            DeterministicFactSnapshot.StudentFactsSnapshot fullSnap = collector.collectStudentFacts(
                    scope, ctx, fullRegistry, null, 5_000L, FIXED_NOW);

            assertThat(fullSnap.degraded()).isFalse();
            assertThat(peak.get()).isBetween(1, 2);
            assertThat(fullSnap.maxObservedConcurrency()).isBetween(1, 2);
            assertThat(fullSnap.questionActions()).isNotNull();
            assertThat(fullSnap.questionActions().markedCount()).isEqualTo(5);
            assertThat(fullSnap.progressContext()).isNotNull();
            assertThat(fullSnap.progressContext().upcomingExamStatus()).isEqualTo("APPROVED");
            assertThat(fullSnap.steps())
                    .extracting(DrivingAgentStep::getTool, DrivingAgentStep::getStatus)
                    .containsExactly(
                            tuple(StudentProfileTool.NAME, DrivingAgentStep.Status.SUCCEEDED),
                            tuple(MockExamStatsTool.NAME, DrivingAgentStep.Status.SUCCEEDED),
                            tuple(WrongBookTool.NAME, DrivingAgentStep.Status.SUCCEEDED),
                            tuple(StudentQuestionActionTool.NAME, DrivingAgentStep.Status.SUCCEEDED),
                            tuple(StudentProgressContextTool.NAME, DrivingAgentStep.Status.SUCCEEDED));

            // Legacy 3-tool registry skips new optional tools without degrading
            DrivingAgentToolRegistry legacyRegistry = new DrivingAgentToolRegistry(List.of(profile, exam, wrong));
            DeterministicFactSnapshot.StudentFactsSnapshot legacySnap = collector.collectStudentFacts(
                    scope, ctx, legacyRegistry, null, 5_000L, FIXED_NOW);
            assertThat(legacySnap.degraded()).isFalse();
            assertThat(legacySnap.questionActions()).isNull();
            assertThat(legacySnap.progressContext()).isNull();
            assertThat(legacySnap.steps()).extracting(DrivingAgentStep::getTool)
                    .containsExactly(StudentProfileTool.NAME, MockExamStatsTool.NAME, WrongBookTool.NAME);

            // Registered optional failure degrades with Chinese caveat; SecurityException propagates
            DrivingAgentTool failingActions = namedFailingTool(StudentQuestionActionTool.NAME,
                    new RuntimeException("db timeout"));
            DrivingAgentTool slowProgress = new DrivingAgentTool() {
                @Override public String name() { return StudentProgressContextTool.NAME; }
                @Override public Object execute(DrivingAgentToolContext c) {
                    try {
                        Thread.sleep(1_500L);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(ex);
                    }
                    return StudentProgressContextTool.Result.empty();
                }
            };
            DrivingAgentToolRegistry failingRegistry = new DrivingAgentToolRegistry(
                    List.of(profile, exam, wrong, failingActions, slowProgress));
            DeterministicFactSnapshot.StudentFactsSnapshot degradedSnap = collector.collectStudentFacts(
                    scope, ctx, failingRegistry, null, 250L, FIXED_NOW);
            assertThat(degradedSnap.degraded()).isTrue();
            assertThat(degradedSnap.questionActions()).isNull();
            assertThat(degradedSnap.progressContext()).isNull();
            assertThat(degradedSnap.caveats()).anyMatch(c -> c.contains("部分事实读取失败"));
            assertThat(degradedSnap.steps())
                    .extracting(DrivingAgentStep::getTool, DrivingAgentStep::getStatus)
                    .containsExactly(
                            tuple(StudentProfileTool.NAME, DrivingAgentStep.Status.SUCCEEDED),
                            tuple(MockExamStatsTool.NAME, DrivingAgentStep.Status.SUCCEEDED),
                            tuple(WrongBookTool.NAME, DrivingAgentStep.Status.SUCCEEDED),
                            tuple(StudentQuestionActionTool.NAME, DrivingAgentStep.Status.FAILED),
                            tuple(StudentProgressContextTool.NAME, DrivingAgentStep.Status.FAILED));

            DrivingAgentTool secFail = namedFailingTool(StudentQuestionActionTool.NAME,
                    new SecurityException("cross-user denied"));
            DrivingAgentToolRegistry secRegistry = new DrivingAgentToolRegistry(
                    List.of(profile, exam, wrong, secFail));
            assertThatThrownBy(() -> collector.collectStudentFacts(
                    scope, ctx, secRegistry, null, 2_000L, FIXED_NOW))
                    .isInstanceOf(SecurityException.class)
                    .hasMessageContaining("cross-user");

            // 9-arg StudentFactsSnapshot compatibility constructor
            DeterministicFactSnapshot.StudentFactsSnapshot compat =
                    new DeterministicFactSnapshot.StudentFactsSnapshot(
                            null,
                            new MockExamStatsTool.Stats(1, 0, 0, null, 0, List.of(), "数据不足",
                                    List.of(), List.of(), List.of()),
                            null, List.of(), List.of(), false, true, FIXED_NOW, 1);
            assertThat(compat.questionActions()).isNull();
            assertThat(compat.progressContext()).isNull();
        } finally {
            collector.shutdown();
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static DrivingAgentToolContext studentCtx(Long userId, int subject, int windowDays) {
        return new DrivingAgentToolContext(
                new SecurityUser(userId, "student", "", "STUDENT", 1L, true),
                new DrivingAgentRequest(subject, windowDays, "帮我复盘", 3),
                Map.of());
    }

    private static BizMockExam mockExam(Long userId, int subject, Integer score,
                                        Integer totalCount, Integer durationSec, LocalDateTime createTime) {
        BizMockExam e = new BizMockExam();
        e.setUserId(userId);
        e.setSubject(subject);
        e.setScore(score);
        e.setTotalCount(totalCount);
        e.setDurationSec(durationSec);
        e.setDetailJson("[]");
        e.setCreateTime(createTime);
        return e;
    }

    private static BizWrongBook wrongRow(Long userId, Long questionId, int times, LocalDateTime lastWrongAt) {
        BizWrongBook row = new BizWrongBook();
        row.setUserId(userId);
        row.setQuestionId(questionId);
        row.setWrongTimes(times);
        row.setLastWrongAt(lastWrongAt);
        return row;
    }

    private static BizQuestion question(Long id, int subject, String chapter, int qType) {
        BizQuestion q = new BizQuestion();
        q.setId(id);
        q.setSubject(subject);
        q.setChapter(chapter);
        q.setQType(qType);
        q.setTitle("题目" + id);
        return q;
    }

    private static BizQuestionAction actionRow(Long userId, Long questionId, boolean fav, boolean marked) {
        BizQuestionAction row = new BizQuestionAction();
        row.setUserId(userId);
        row.setQuestionId(questionId);
        row.setFavorite(fav);
        row.setMarked(marked);
        return row;
    }

    private static BizExamRegistration reg(Long studentId, String subject, LocalDate examDate,
                                           String status, Long venueId) {
        BizExamRegistration r = new BizExamRegistration();
        r.setStudentId(studentId);
        r.setExamSubject(subject);
        r.setExamDate(examDate);
        r.setStatus(status);
        r.setVenueId(venueId);
        return r;
    }

    private static BizAppointment appt(Long studentId, LocalDateTime time, String status) {
        BizAppointment a = new BizAppointment();
        a.setStudentId(studentId);
        a.setAppointmentTime(time);
        a.setStatus(status);
        return a;
    }

    private static BizTraining training(Long studentId, LocalDate date, BigDecimal durationHours) {
        BizTraining t = new BizTraining();
        t.setStudentId(studentId);
        t.setTrainingDate(date);
        t.setDurationHours(durationHours);
        return t;
    }

    private static DrivingAgentTool stubTool(String name, AtomicInteger active, AtomicInteger peak,
                                             long sleepMs, Object value) {
        return new DrivingAgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Object execute(DrivingAgentToolContext context) {
                int c = active.incrementAndGet();
                peak.accumulateAndGet(c, Math::max);
                try {
                    Thread.sleep(sleepMs);
                    return value;
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(ex);
                } finally {
                    active.decrementAndGet();
                }
            }
        };
    }

    private static DrivingAgentTool namedFailingTool(String name, RuntimeException error) {
        return new DrivingAgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Object execute(DrivingAgentToolContext context) {
                throw error;
            }
        };
    }
}
