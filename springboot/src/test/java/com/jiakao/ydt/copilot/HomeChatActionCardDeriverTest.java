package com.jiakao.ydt.copilot;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.jiakao.ydt.ai.chatagent.HomeChatReadRepository;
import com.jiakao.ydt.ai.chatagent.HomeChatToolContext;
import com.jiakao.ydt.copilot.config.CopilotActionProperties;
import com.jiakao.ydt.copilot.dto.AiActionCardVO;
import com.jiakao.ydt.copilot.service.HomeChatActionCardDeriver;
import com.jiakao.ydt.dto.SchoolPublicCardVO;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.reviewinsight.dto.InsightTagVO;
import com.jiakao.ydt.reviewinsight.dto.ReviewInsightVO;
import com.jiakao.ydt.reviewinsight.service.ReviewInsightService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.QuestionQueryService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class HomeChatActionCardDeriverTest {

    private CopilotActionProperties properties;
    private SysStudentMapper studentMapper;
    private SysSchoolMapper schoolMapper;
    private SysCoachMapper coachMapper;
    private SysUserMapper userMapper;
    private BizAppointmentMapper appointmentMapper;
    private QuestionQueryService questionQueryService;
    private ReviewInsightService reviewInsightService;
    private HomeChatActionCardDeriver deriver;

    private static final LocalDateTime FIXED_NOW = LocalDateTime.of(2026, 12, 26, 10, 0);

    @BeforeAll
    static void initMybatisTables() {
        MybatisConfiguration cfg = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(cfg, "copilot-deriver-test");
        assistant.setCurrentNamespace(HomeChatActionCardDeriverTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, SysSchool.class);
        TableInfoHelper.initTableInfo(assistant, SysCoach.class);
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, BizAppointment.class);
    }

    @BeforeEach
    void setUp() {
        properties = new CopilotActionProperties();
        studentMapper = mock(SysStudentMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        userMapper = mock(SysUserMapper.class);
        appointmentMapper = mock(BizAppointmentMapper.class);
        questionQueryService = mock(QuestionQueryService.class);
        reviewInsightService = mock(ReviewInsightService.class);
        deriver = new HomeChatActionCardDeriver(
                properties, studentMapper, schoolMapper, coachMapper, userMapper,
                appointmentMapper, questionQueryService, reviewInsightService);
    }

    @Test
    void schoolCompareAppliesBudgetAndC2FilterWithReviewTagsForGuestAndUnenrolledStudentOnly() {
        SchoolPublicCardVO s1 = schoolCard(1L, "星辰驾校", "武汉", 3200, 3400, 4.9, 20L);
        SchoolPublicCardVO s2 = schoolCard(2L, "高端驾校", "武汉", 4200, 4600, 4.95, 30L);
        SchoolPublicCardVO s3 = schoolCard(3L, "光谷驾校", "武汉", 3100, 3480, 4.7, 15L);

        when(reviewInsightService.getPublicBatch(eq("SCHOOL"), any())).thenReturn(Map.of(
                1L, new ReviewInsightVO("SCHOOL", 1L, "READY", 20, 15, 4.9,
                        "学员一致认可教学耐心和约车速度。", List.of(),
                        List.of(new InsightTagVO("教学耐心", 12), new InsightTagVO("约车响应快", 8), new InsightTagVO("收费透明", 5)),
                        List.of(new InsightTagVO("周末排队久", 2)), true, FIXED_NOW)));

        // 1. GUEST gets filtered C2 <= 3500 schools (s1, s3), with review pros/cons/summary attached
        HomeChatToolContext guestCtx = HomeChatToolContext.of(null, FIXED_NOW, null);
        guestCtx.addQueriedSchools(List.of(s1, s2, s3));
        List<AiActionCardVO> guestCards = deriver.derive(null, "武汉 3500 以内评分最高的 C2 驾校有哪些？", null, guestCtx);

        assertThat(guestCards).hasSize(1);
        AiActionCardVO card = guestCards.get(0);
        assertThat(card.getType()).isEqualTo(AiActionCardVO.TYPE_SCHOOL_COMPARE);
        assertThat(card.getSchools()).extracting(AiActionCardVO.SchoolOption::schoolId).containsExactly(1L, 3L);
        assertThat(card.getSchools().get(0).pros()).containsExactly("教学耐心", "约车响应快");
        assertThat(card.getSchools().get(0).cons()).containsExactly("周末排队久");
        assertThat(card.getSchools().get(0).summary()).contains("教学耐心");

        // 2. Unenrolled STUDENT also gets SCHOOL_COMPARE
        SecurityUser unenrolled = new SecurityUser(11L, "stu11", "", "STUDENT", null, true);
        SysStudent unenrolledProfile = new SysStudent();
        unenrolledProfile.setId(110L);
        unenrolledProfile.setUserId(11L);
        unenrolledProfile.setSchoolId(null);
        when(studentMapper.selectOne(any())).thenReturn(unenrolledProfile);
        HomeChatToolContext unenrolledCtx = HomeChatToolContext.of(unenrolled, FIXED_NOW, null);
        unenrolledCtx.addQueriedSchools(List.of(s1, s2));
        assertThat(deriver.derive(unenrolled, "推荐驾校", null, unenrolledCtx))
                .extracting(AiActionCardVO::getType).containsExactly(AiActionCardVO.TYPE_SCHOOL_COMPARE);

        // 3. Enrolled STUDENT must NOT get SCHOOL_COMPARE
        SecurityUser enrolled = new SecurityUser(12L, "stu12", "", "STUDENT", 1L, true);
        SysStudent enrolledProfile = new SysStudent();
        enrolledProfile.setId(120L);
        enrolledProfile.setUserId(12L);
        enrolledProfile.setSchoolId(1L);
        when(studentMapper.selectOne(any())).thenReturn(enrolledProfile);
        HomeChatToolContext enrolledCtx = HomeChatToolContext.of(enrolled, FIXED_NOW, null);
        enrolledCtx.addQueriedSchools(List.of(s1, s2));
        assertThat(deriver.derive(enrolled, "武汉哪家驾校好", null, enrolledCtx)).isEmpty();

        // 4. B-side SCHOOL/COACH/ADMIN must NOT get SCHOOL_COMPARE
        SecurityUser coachUser = new SecurityUser(21L, "coach1", "", "COACH", 1L, true);
        HomeChatToolContext coachCtx = HomeChatToolContext.of(coachUser, FIXED_NOW, null);
        coachCtx.addQueriedSchools(List.of(s1));
        assertThat(deriver.derive(coachUser, "对比驾校", null, coachCtx)).isEmpty();
    }

    @Test
    void appointmentPrefillUsesSubject2Or3FiltersEnabledCoachesCaps20PrioritizesBoundAndDetectsConflicts() {
        SecurityUser student = new SecurityUser(50L, "stu50", "", "STUDENT", 1L, true);
        SysStudent profile = new SysStudent();
        profile.setId(500L);
        profile.setUserId(50L);
        profile.setSchoolId(1L);
        profile.setCoachId(22L); // bound coach
        profile.setLearningStage(2);
        when(studentMapper.selectOne(any())).thenReturn(profile);

        SysSchool school = new SysSchool();
        school.setId(1L);
        school.setName("光谷星辰驾校");
        school.setStatus(1);
        when(schoolMapper.selectById(1L)).thenReturn(school);

        // Create 25 coaches: 24 enabled + 1 disabled (coach 19)
        List<SysCoach> coaches = new ArrayList<>();
        List<SysUser> users = new ArrayList<>();
        for (long i = 1; i <= 25; i++) {
            SysCoach c = new SysCoach();
            c.setId(i);
            c.setUserId(1000L + i);
            c.setSchoolId(1L);
            coaches.add(c);

            SysUser u = new SysUser();
            u.setId(1000L + i);
            u.setUsername("coach" + i);
            u.setNickname(i == 22L ? "张教练" : (i == 24L ? "李教练" : "教练" + i));
            u.setStatus(i == 19L ? 0 : 1);
            users.add(u);
        }
        when(coachMapper.selectList(any())).thenReturn(coaches);
        when(userMapper.selectBatchIds(any())).thenReturn(users);

        // Existing exact conflict on tomorrow 09:00 for coach 24 (mentioned coach!)
        BizAppointment conflict = new BizAppointment();
        conflict.setId(901L);
        conflict.setSchoolId(1L);
        conflict.setCoachId(24L);
        conflict.setStudentId(999L);
        conflict.setAppointmentTime(LocalDateTime.of(2026, 12, 27, 9, 0));
        conflict.setStatus("BOOKED");
        when(appointmentMapper.selectList(any())).thenReturn(List.of(conflict));

        HomeChatToolContext ctx = HomeChatToolContext.of(student, FIXED_NOW, null);
        List<AiActionCardVO> cards = deriver.derive(student, "帮我约明天上午李教练科三练车", null, ctx);

        assertThat(cards).hasSize(1);
        AiActionCardVO card = cards.get(0);
        assertThat(card.getType()).isEqualTo(AiActionCardVO.TYPE_APPOINTMENT_PREFILL);
        assertThat(card.getDefaultSubjectType()).isEqualTo("SUBJECT3");
        assertThat(card.getDefaultCoachId()).isEqualTo(24L);
        assertThat(card.getDefaultCoachName()).isEqualTo("李教练");
        assertThat(card.getSuggestedTime()).isEqualTo("2026-12-27 09:00:00");
        assertThat(card.getHasConflict()).isTrue();
        assertThat(card.getConflictReason()).contains("冲突");
        assertThat(card.getCandidateSlots()).hasSize(3).doesNotContain("2026-12-27 09:00:00");
        assertThat(card.getCoaches()).hasSize(20);
        // Mentioned coach 24 first, bound coach 22 second (with isBound=true), disabled coach 19 excluded
        assertThat(card.getCoaches().get(0).coachId()).isEqualTo(24L);
        assertThat(card.getCoaches().get(1).coachId()).isEqualTo(22L);
        assertThat(card.getCoaches().get(1).isBound()).isTrue();
        assertThat(card.getCoaches()).extracting(AiActionCardVO.CoachOption::coachId).doesNotContain(19L);

        // Pure query phrasing must NOT trigger APPOINTMENT_PREFILL
        assertThat(deriver.derive(student, "查一下我最近的练车预约记录", null, ctx)).isEmpty();
    }

    @Test
    void appointmentPrefillNeverDerivedForUnenrolledStudentOrGuest() {
        SecurityUser unenrolled = new SecurityUser(51L, "stu51", "", "STUDENT", null, true);
        SysStudent profile = new SysStudent();
        profile.setId(510L);
        profile.setUserId(51L);
        profile.setSchoolId(null);
        when(studentMapper.selectOne(any())).thenReturn(profile);

        HomeChatToolContext ctx = HomeChatToolContext.of(unenrolled, FIXED_NOW, null);
        assertThat(deriver.derive(unenrolled, "帮我约明天上午科二练车", null, ctx)).isEmpty();

        HomeChatToolContext guestCtx = HomeChatToolContext.of(null, FIXED_NOW, null);
        assertThat(deriver.derive(null, "帮我约明天上午科二练车", null, guestCtx)).isEmpty();
    }

    @Test
    void smartDrillLaunchValidatesChapterAgainstAllowlistAndBlocksGuests() {
        SecurityUser student = new SecurityUser(60L, "stu60", "", "STUDENT", 1L, true);
        SysStudent profile = new SysStudent();
        profile.setId(600L);
        profile.setUserId(60L);
        profile.setSchoolId(1L);
        profile.setLearningStage(1);
        when(studentMapper.selectOne(any())).thenReturn(profile);
        when(questionQueryService.chapters(1)).thenReturn(List.of("交通信号", "高速公路", "道路交通安全法规"));

        // 1. Valid chapter alias ("信号" -> normalized to "交通信号") from weakDrillHint
        HomeChatToolContext ctx1 = HomeChatToolContext.of(student, FIXED_NOW, 1);
        ctx1.setWeakDrillHintIfAbsent(new HomeChatReadRepository.WeakDrillHint(1, "信号"));
        List<AiActionCardVO> cards1 = deriver.derive(student, "看看我错题本薄弱点", 1, ctx1);

        assertThat(cards1).hasSize(1);
        AiActionCardVO drill1 = cards1.get(0);
        assertThat(drill1.getType()).isEqualTo(AiActionCardVO.TYPE_SMART_DRILL_LAUNCH);
        assertThat(drill1.getSubject()).isEqualTo(1);
        assertThat(drill1.getMode()).isEqualTo("SMART_DRILL");
        assertThat(drill1.getChapter()).isEqualTo("交通信号");
        assertThat(drill1.getQuestionCount()).isBetween(10, 20);
        assertThat(drill1.getRoutePath()).isEqualTo("/app/mock-exam");

        // 2. Unlisted/dirty chapter must become null (comprehensive drill), never pass unverified string
        HomeChatToolContext ctx2 = HomeChatToolContext.of(student, FIXED_NOW, 1);
        ctx2.setWeakDrillHintIfAbsent(new HomeChatReadRepository.WeakDrillHint(1, "不存在的野章节"));
        List<AiActionCardVO> cards2 = deriver.derive(student, "我要刷20道题巩固一下", 1, ctx2);

        assertThat(cards2).hasSize(1);
        assertThat(cards2.get(0).getChapter()).isNull();
        assertThat(cards2.get(0).getQuestionCount()).isEqualTo(20);

        // 3. Guest must NEVER get SMART_DRILL_LAUNCH
        HomeChatToolContext guestCtx = HomeChatToolContext.of(null, FIXED_NOW, 1);
        assertThat(deriver.derive(null, "我交警手势老错，想刷15道题巩固", 1, guestCtx)).isEmpty();
    }

    @Test
    void featureFlagDisabledReturnsEmptyListWithoutAnyDbLookups() {
        properties.setEnabled(false);
        HomeChatToolContext ctx = HomeChatToolContext.of(null, FIXED_NOW, null);
        ctx.addQueriedSchools(List.of(schoolCard(1L, "星辰驾校", "武汉", 3200, 3400, 4.9, 20L)));

        assertThat(deriver.derive(null, "武汉驾校推荐", null, ctx)).isEmpty();
        verifyNoInteractions(studentMapper, schoolMapper, coachMapper, appointmentMapper, reviewInsightService);
    }

    @Test
    void bookingPolicyQuestionDoesNotTriggerPrefillAndAfternoonSeparatedHourResolvesTo1500() {
        SecurityUser student = new SecurityUser(10L, "stu10", "", "STUDENT", 1L, true);
        SysStudent st = new SysStudent();
        st.setId(100L);
        st.setUserId(10L);
        st.setSchoolId(1L);
        st.setCoachId(3L);
        st.setLearningStage(2);
        when(studentMapper.selectOne(any())).thenReturn(st);

        // P1-1: pure policy question ("预约练车一般提前多久？") must NOT trigger APPOINTMENT_PREFILL
        HomeChatToolContext policyCtx = HomeChatToolContext.of(student, FIXED_NOW, null);
        assertThat(deriver.derive(student, "预约练车一般提前多久？", null, policyCtx)).isEmpty();
        assertThat(deriver.derive(student, "怎么预约练车流程是什么？", null, policyCtx)).isEmpty();

        // P1-5: "帮我约明天下午张教练3点练车" must resolve 3点 -> 15:00:00 (not 07:00:00)
        SysSchool school = new SysSchool();
        school.setId(1L);
        school.setName("光谷星辰驾校");
        school.setStatus(1);
        when(schoolMapper.selectById(1L)).thenReturn(school);

        SysCoach coach = new SysCoach();
        coach.setId(3L);
        coach.setUserId(30L);
        coach.setSchoolId(1L);
        when(coachMapper.selectList(any())).thenReturn(List.of(coach));

        SysUser coachUser = new SysUser();
        coachUser.setId(30L);
        coachUser.setNickname("张教练");
        coachUser.setStatus(1);
        when(userMapper.selectBatchIds(any())).thenReturn(List.of(coachUser));
        when(appointmentMapper.selectList(any())).thenReturn(List.of());

        HomeChatToolContext bookingCtx = HomeChatToolContext.of(student, FIXED_NOW, null);
        List<AiActionCardVO> cards = deriver.derive(student, "帮我约明天下午张教练3点练车", null, bookingCtx);
        assertThat(cards).hasSize(1);
        assertThat(cards.get(0).getType()).isEqualTo(AiActionCardVO.TYPE_APPOINTMENT_PREFILL);
        assertThat(cards.get(0).getSuggestedTime()).isEqualTo("2026-12-27 15:00:00");
    }

    private static SchoolPublicCardVO schoolCard(
            Long id, String name, String city, int c1, int c2, double rating, long count) {
        SchoolPublicCardVO vo = new SchoolPublicCardVO();
        vo.setId(id);
        vo.setName(name);
        vo.setCity(city);
        vo.setPriceC1(BigDecimal.valueOf(c1));
        vo.setPriceC2(BigDecimal.valueOf(c2));
        vo.setRatingAvg(BigDecimal.valueOf(rating));
        vo.setRatingCount(count);
        return vo;
    }
}
