package com.jiakao.ydt.service;

import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.controller.ExamRegistrationController;
import com.jiakao.ydt.dto.ExamReadinessDto;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 12123 站内约考协同工作台（AC-EX-02 / AC-EX-03）后端单元测试：
 * 覆盖考前资格自检（建档/阶段/10日挂科冷却/去重/备考充分度）与 12123 官方预约回执登记。
 */
class ExamReadinessAndOfficialBookingTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final LocalDate FIXED_TODAY = LocalDate.of(2026, 12, 27);
    private static final Clock FIXED_CLOCK = Clock.fixed(
            FIXED_TODAY.atTime(10, 0).atZone(SHANGHAI).toInstant(), SHANGHAI);

    private BizExamRegistrationMapper registrationMapper;
    private SysStudentMapper studentMapper;
    private BizExamVenueMapper venueMapper;
    private BizMockExamMapper mockExamMapper;
    private BizTrainingMapper trainingMapper;
    private ExamReadinessService readinessService;
    private ExamRegistrationCommandService commandService;

    @BeforeEach
    void setUp() {
        registrationMapper = mock(BizExamRegistrationMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        venueMapper = mock(BizExamVenueMapper.class);
        mockExamMapper = mock(BizMockExamMapper.class);
        trainingMapper = mock(BizTrainingMapper.class);
        readinessService = new ExamReadinessService(
                studentMapper, registrationMapper, mockExamMapper, trainingMapper, FIXED_CLOCK);
        commandService = new ExamRegistrationCommandService(registrationMapper, studentMapper, venueMapper);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void readinessPassesWhenEnrolledStageMatchesNoCooldownAndTheoryMocksMeetThreshold() {
        SecurityUser user = new SecurityUser(101L, "stu1", "", Roles.STUDENT, 10L, true);
        SysStudent student = student(11L, 101L, 10L, 1);
        when(studentMapper.selectOne(any())).thenReturn(student);
        when(registrationMapper.selectList(any())).thenReturn(List.of());
        when(mockExamMapper.selectList(any())).thenReturn(List.of(
                mockExam(1, 95), mockExam(1, 92), mockExam(1, 88)));

        ExamReadinessDto dto = readinessService.evaluate(user, "SUBJECT1");

        assertThat(dto.getExamSubject()).isEqualTo("SUBJECT1");
        assertThat(dto.getSubjectLabel()).isEqualTo("科目一");
        assertThat(dto.isEnrolled()).isTrue();
        assertThat(dto.isReadyToSubmit()).isTrue();
        assertThat(dto.getOverallLevel()).isEqualTo("READY");
        assertThat(dto.getCooldownDaysRemaining()).isZero();
        assertThat(dto.isHasActiveRegistration()).isFalse();
        assertThat(dto.getEarliestRecommendedDate()).isEqualTo(FIXED_TODAY.plusDays(3));
        assertThat(dto.getChecks()).hasSize(4);
        assertThat(dto.getChecks()).allMatch(item -> "PASS".equals(item.getStatus()));
        assertThat(dto.getPreparationChecklist()).isNotEmpty();
    }

    @Test
    void readinessBlocksWhenWithinTenDayCooldownAfterFailedExam() {
        SecurityUser user = new SecurityUser(102L, "stu2", "", Roles.STUDENT, 10L, true);
        SysStudent student = student(12L, 102L, 10L, 2);
        when(studentMapper.selectOne(any())).thenReturn(student);

        BizExamRegistration failed = new BizExamRegistration();
        failed.setId(9L);
        failed.setStudentId(12L);
        failed.setExamSubject("SUBJECT2");
        failed.setStatus("FAILED");
        failed.setExamDate(FIXED_TODAY.minusDays(4));
        failed.setUpdateTime(LocalDateTime.of(2026, 12, 23, 15, 0));
        when(registrationMapper.selectList(any())).thenReturn(List.of(failed));
        when(trainingMapper.selectList(any())).thenReturn(List.of(
                training("SUBJECT2", new BigDecimal("2.0")),
                training("SUBJECT2", new BigDecimal("2.0"))));

        ExamReadinessDto dto = readinessService.evaluate(user, "SUBJECT2");

        assertThat(dto.isReadyToSubmit()).isFalse();
        assertThat(dto.getOverallLevel()).isEqualTo("BLOCKED");
        assertThat(dto.getCooldownDaysRemaining()).isEqualTo(6);
        assertThat(dto.getEarliestRecommendedDate()).isEqualTo(FIXED_TODAY.plusDays(6));
        assertThat(dto.getChecks())
                .filteredOn(c -> "RETEST_COOLDOWN".equals(c.getKey()))
                .singleElement()
                .satisfies(c -> {
                    assertThat(c.getStatus()).isEqualTo("BLOCK");
                    assertThat(c.getDetail()).contains("10");
                });
    }

    @Test
    void readinessBlocksOnUnenrolledOrActiveRegistrationOrAlreadyPassed() {
        SecurityUser user = new SecurityUser(103L, "stu3", "", Roles.STUDENT, null, true);
        when(studentMapper.selectOne(any())).thenReturn(student(13L, 103L, null, 1));
        when(registrationMapper.selectList(any())).thenReturn(List.of());
        when(mockExamMapper.selectList(any())).thenReturn(List.of());

        ExamReadinessDto unenrolled = readinessService.evaluate(user, "SUBJECT1");
        assertThat(unenrolled.isEnrolled()).isFalse();
        assertThat(unenrolled.isReadyToSubmit()).isFalse();
        assertThat(unenrolled.getOverallLevel()).isEqualTo("BLOCKED");

        // Active APPROVED registration blocks duplicate submission
        SysStudent enrolled = student(13L, 103L, 10L, 2);
        when(studentMapper.selectOne(any())).thenReturn(enrolled);
        BizExamRegistration active = new BizExamRegistration();
        active.setId(55L);
        active.setStudentId(13L);
        active.setExamSubject("SUBJECT2");
        active.setStatus("APPROVED");
        when(registrationMapper.selectList(any())).thenReturn(List.of(active));
        when(trainingMapper.selectList(any())).thenReturn(List.of());

        ExamReadinessDto dup = readinessService.evaluate(user, "SUBJECT2");
        assertThat(dup.isHasActiveRegistration()).isTrue();
        assertThat(dup.isReadyToSubmit()).isFalse();
        assertThat(dup.getOverallLevel()).isEqualTo("BLOCKED");

        // Already passed subject1 (stage 2)
        when(registrationMapper.selectList(any())).thenReturn(List.of());
        ExamReadinessDto passed = readinessService.evaluate(user, "SUBJECT1");
        assertThat(passed.isReadyToSubmit()).isFalse();
        assertThat(passed.getOverallLevel()).isEqualTo("BLOCKED");
    }

    @Test
    void readinessReturnsAdvisoryWhenPracticalTrainingIsInsufficientAndRejectsInvalidSubject() {
        SecurityUser user = new SecurityUser(104L, "stu4", "", Roles.STUDENT, 10L, true);
        when(studentMapper.selectOne(any())).thenReturn(student(14L, 104L, 10L, 3));
        when(registrationMapper.selectList(any())).thenReturn(List.of());
        when(trainingMapper.selectList(any())).thenReturn(List.of());

        ExamReadinessDto dto = readinessService.evaluate(user, "SUBJECT3");
        assertThat(dto.isReadyToSubmit()).isTrue();
        assertThat(dto.getOverallLevel()).isEqualTo("ADVISORY");
        assertThat(dto.getChecks())
                .filteredOn(c -> "PREPARATION_EVIDENCE".equals(c.getKey()))
                .singleElement()
                .satisfies(c -> assertThat(c.getStatus()).isEqualTo("WARN"));

        assertThatThrownBy(() -> readinessService.evaluate(user, "INVALID"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void syncOfficialBookingEnforcesOwnershipApprovedStatusWhitelistAndSanitizesReceipt() throws Exception {
        Method svcSync = ExamRegistrationCommandService.class.getMethod(
                "syncOfficialBooking", SecurityUser.class, Long.class, String.class, String.class);
        assertThat(svcSync.isAnnotationPresent(Transactional.class)).isTrue();

        SecurityUser owner = new SecurityUser(501L, "stu", "", Roles.STUDENT, 10L, true);
        SysStudent ownerStudent = student(5L, 501L, 10L, 2);
        when(studentMapper.selectOne(any())).thenReturn(ownerStudent);

        // Ownership violation
        BizExamRegistration others = new BizExamRegistration();
        others.setId(80L);
        others.setStudentId(99L);
        others.setStatus("APPROVED");
        when(registrationMapper.selectById(80L)).thenReturn(others);
        assertThatThrownBy(() -> commandService.syncOfficialBooking(owner, 80L, "BOOKED", "202612270001"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("本人");

        // Non-APPROVED violation
        BizExamRegistration submitted = new BizExamRegistration();
        submitted.setId(81L);
        submitted.setStudentId(5L);
        submitted.setStatus("SUBMITTED");
        when(registrationMapper.selectById(81L)).thenReturn(submitted);
        assertThatThrownBy(() -> commandService.syncOfficialBooking(owner, 81L, "BOOKED", "202612270001"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("审核通过");

        // Valid APPROVED sync
        BizExamRegistration approved = new BizExamRegistration();
        approved.setId(82L);
        approved.setStudentId(5L);
        approved.setStatus("APPROVED");
        when(registrationMapper.selectById(82L)).thenReturn(approved);

        assertThatThrownBy(() -> commandService.syncOfficialBooking(owner, 82L, "HACKED", "123"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> commandService.syncOfficialBooking(owner, 82L, "BOOKED", "A".repeat(65)))
                .isInstanceOf(BusinessException.class);

        BizExamRegistration updated = commandService.syncOfficialBooking(
                owner, 82L, "confirmed", "  12123-\u0007202612270088  ");
        assertThat(updated.getOfficialBookingStatus()).isEqualTo("CONFIRMED");
        assertThat(updated.getOfficialReceiptNo()).isEqualTo("12123-202612270088");
        assertThat(updated.getOfficialBookedAt()).isNotNull();
        verify(registrationMapper).updateById(approved);

        // Reset back to NOT_BOOKED clears booked timestamp
        BizExamRegistration reset = commandService.syncOfficialBooking(owner, 82L, "NOT_BOOKED", "   ");
        assertThat(reset.getOfficialBookingStatus()).isEqualTo("NOT_BOOKED");
        assertThat(reset.getOfficialReceiptNo()).isNull();
        assertThat(reset.getOfficialBookedAt()).isNull();
    }

    @Test
    void controllerExposesReadinessAndOfficialBookingEndpoints() throws Exception {
        SecurityUser studentUser = new SecurityUser(501L, "stu", "", Roles.STUDENT, 10L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(studentUser, null, studentUser.getAuthorities()));

        ExamReadinessService mockReadiness = mock(ExamReadinessService.class);
        ExamRegistrationCommandService mockCmd = mock(ExamRegistrationCommandService.class);
        ExamReadinessDto dto = new ExamReadinessDto();
        dto.setExamSubject("SUBJECT1");
        dto.setSubjectLabel("科目一");
        dto.setEnrolled(true);
        dto.setReadyToSubmit(true);
        dto.setOverallLevel("READY");
        when(mockReadiness.evaluate(studentUser, "SUBJECT1")).thenReturn(dto);

        BizExamRegistration saved = new BizExamRegistration();
        saved.setId(82L);
        saved.setStatus("APPROVED");
        saved.setOfficialBookingStatus("BOOKED");
        saved.setOfficialReceiptNo("R-20261227");
        when(mockCmd.syncOfficialBooking(studentUser, 82L, "BOOKED", "R-20261227")).thenReturn(saved);

        ExamRegistrationController controller = new ExamRegistrationController(
                registrationMapper, studentMapper, mock(SysCoachMapper.class),
                mock(UserDisplayService.class), mockCmd, mockReadiness);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/exam-registrations/readiness").param("examSubject", "SUBJECT1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.examSubject").value("SUBJECT1"))
                .andExpect(jsonPath("$.data.readyToSubmit").value(true));

        mvc.perform(put("/exam-registrations/82/official-booking")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"officialBookingStatus\":\"BOOKED\",\"officialReceiptNo\":\"R-20261227\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.officialBookingStatus").value("BOOKED"))
                .andExpect(jsonPath("$.data.officialReceiptNo").value("R-20261227"));
    }

    private static SysStudent student(Long id, Long userId, Long schoolId, Integer stage) {
        SysStudent st = new SysStudent();
        st.setId(id);
        st.setUserId(userId);
        st.setSchoolId(schoolId);
        st.setLearningStage(stage);
        return st;
    }

    private static BizMockExam mockExam(int subject, int score) {
        BizMockExam m = new BizMockExam();
        m.setSubject(subject);
        m.setScore(score);
        m.setCreateTime(LocalDateTime.ofInstant(Instant.now(FIXED_CLOCK), SHANGHAI));
        return m;
    }

    private static BizTraining training(String subjectType, BigDecimal hours) {
        BizTraining t = new BizTraining();
        t.setSubjectType(subjectType);
        t.setDurationHours(hours);
        return t;
    }
}
