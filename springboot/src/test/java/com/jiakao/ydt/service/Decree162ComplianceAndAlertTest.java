package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.jiakao.ydt.agent.coach.CoachStudentDetailCollector;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.alert.config.AlertProperties;
import com.jiakao.ydt.alert.monitor.AlertScheduledMonitor;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.ExamPolicyProperties;
import com.jiakao.ydt.controller.ExamRegistrationController;
import com.jiakao.ydt.controller.SchoolExamPolicyController;
import com.jiakao.ydt.dto.ExamReadinessDto;
import com.jiakao.ydt.dto.SchoolExamPolicyRequest;
import com.jiakao.ydt.dto.SchoolExamPolicyVO;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizMockExam;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.BizVehicle;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.BizVehicleMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 公安部 162 号令合规闭环与到期预警单元测试（AC-S2-04 / AC-S2-05）。
 */
class Decree162ComplianceAndAlertTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 29);
    private static final Clock FIXED_CLOCK = Clock.fixed(
            TODAY.atTime(9, 0).atZone(SHANGHAI).toInstant(), SHANGHAI);

    private SysStudentMapper studentMapper;
    private SysSchoolMapper schoolMapper;
    private SysCoachMapper coachMapper;
    private SysUserMapper userMapper;
    private BizExamRegistrationMapper registrationMapper;
    private BizExamVenueMapper venueMapper;
    private BizMockExamMapper mockExamMapper;
    private BizTrainingMapper trainingMapper;
    private BizVehicleMapper vehicleMapper;
    private ExamPolicyProperties policyProperties;
    private ExamReadinessService readinessService;
    private ExamRegistrationCommandService commandService;

    @BeforeAll
    static void initMybatisTables() {
        MybatisConfiguration cfg = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(cfg, "decree162-test");
        assistant.setCurrentNamespace(Decree162ComplianceAndAlertTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, SysSchool.class);
        TableInfoHelper.initTableInfo(assistant, SysCoach.class);
        TableInfoHelper.initTableInfo(assistant, BizExamRegistration.class);
        TableInfoHelper.initTableInfo(assistant, BizTraining.class);
        TableInfoHelper.initTableInfo(assistant, BizVehicle.class);
    }

    @BeforeEach
    void setUp() {
        studentMapper = mock(SysStudentMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        userMapper = mock(SysUserMapper.class);
        registrationMapper = mock(BizExamRegistrationMapper.class);
        venueMapper = mock(BizExamVenueMapper.class);
        mockExamMapper = mock(BizMockExamMapper.class);
        trainingMapper = mock(BizTrainingMapper.class);
        vehicleMapper = mock(BizVehicleMapper.class);
        policyProperties = new ExamPolicyProperties();
        readinessService = new ExamReadinessService(
                studentMapper, registrationMapper, mockExamMapper, trainingMapper,
                FIXED_CLOCK, schoolMapper, policyProperties);
        commandService = new ExamRegistrationCommandService(
                registrationMapper, studentMapper, venueMapper, null,
                schoolMapper, trainingMapper, policyProperties, FIXED_CLOCK);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void subject1PassAtStage1AutoIssuesThreeYearPermitWhileHigherStageRespectsMonotonicGuard() {
        SecurityUser schoolUser = new SecurityUser(4L, "school1", "", Roles.SCHOOL, 10L, true);

        // Stage 1 passes SUBJECT1 -> advances to stage 2 and auto-issues 3-year permit
        BizExamRegistration reg1 = new BizExamRegistration();
        reg1.setId(101L);
        reg1.setSchoolId(10L);
        reg1.setStudentId(21L);
        reg1.setExamSubject("SUBJECT1");
        reg1.setExamDate(LocalDate.of(2026, 12, 20));
        reg1.setStatus("APPROVED");
        when(registrationMapper.selectById(101L)).thenReturn(reg1);

        SysStudent s1 = student(21L, 501L, 10L, 1);
        when(studentMapper.selectById(21L)).thenReturn(s1);

        commandService.updateStatus(schoolUser, 101L, "PASSED", 96);

        assertThat(s1.getLearningStage()).isEqualTo(2);
        assertThat(s1.getLearningPermitIssueDate()).isEqualTo(LocalDate.of(2026, 12, 20));
        assertThat(s1.getLearningPermitExpireDate()).isEqualTo(LocalDate.of(2029, 12, 20));
        verify(studentMapper).updateById(s1);

        // Stage 4 passes SUBJECT1 -> monotonic guard must NOT touch studentMapper.updateById
        clearInvocations(studentMapper);
        BizExamRegistration reg2 = new BizExamRegistration();
        reg2.setId(102L);
        reg2.setSchoolId(10L);
        reg2.setStudentId(22L);
        reg2.setExamSubject("SUBJECT1");
        reg2.setExamDate(TODAY);
        reg2.setStatus("APPROVED");
        when(registrationMapper.selectById(102L)).thenReturn(reg2);

        SysStudent advanced = student(22L, 502L, 10L, 4);
        when(studentMapper.selectById(22L)).thenReturn(advanced);

        commandService.updateStatus(schoolUser, 102L, "PASSED");

        assertThat(advanced.getLearningStage()).isEqualTo(4);
        assertThat(advanced.getLearningPermitIssueDate()).isNull();
        verify(studentMapper, never()).updateById(advanced);
    }

    @Test
    void manualLearningPermitCalibrationEnforcesOwnershipValidationAndAuditLog() throws Exception {
        Method m = ExamRegistrationCommandService.class.getMethod(
                "updateLearningPermit", SecurityUser.class, Long.class, LocalDate.class, LocalDate.class);
        assertThat(m.isAnnotationPresent(AuditLog.class)).isTrue();
        assertThat(m.isAnnotationPresent(Transactional.class)).isTrue();

        SysStudent st = student(31L, 601L, 10L, 2);
        when(studentMapper.selectById(31L)).thenReturn(st);

        SecurityUser otherSchool = new SecurityUser(9L, "school2", "", Roles.SCHOOL, 99L, true);
        assertThatThrownBy(() -> commandService.updateLearningPermit(otherSchool, 31L, LocalDate.of(2026, 6, 1), null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("本校");

        SecurityUser sameSchool = new SecurityUser(4L, "school1", "", Roles.SCHOOL, 10L, true);
        assertThatThrownBy(() -> commandService.updateLearningPermit(
                sameSchool, 31L, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 5, 1)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("晚于");

        SysStudent updated = commandService.updateLearningPermit(sameSchool, 31L, LocalDate.of(2026, 6, 1), null);
        assertThat(updated.getLearningPermitIssueDate()).isEqualTo(LocalDate.of(2026, 6, 1));
        assertThat(updated.getLearningPermitExpireDate()).isEqualTo(LocalDate.of(2029, 6, 1));
        verify(studentMapper).updateById(st);
    }

    @Test
    void permitValidityHandlesHistoricalNullWarnWindowAndExpiredBlockInReadinessAndCreate() {
        SecurityUser user = new SecurityUser(501L, "stu", "", Roles.STUDENT, 10L, true);
        when(registrationMapper.selectList(any())).thenReturn(List.of());
        when(trainingMapper.selectList(any())).thenReturn(List.of(training("SUBJECT2", new BigDecimal("18.0"))));

        // 1. Historical NULL permit -> PASS with friendly 12123 note
        SysStudent legacy = student(11L, 501L, 10L, 2);
        when(studentMapper.selectOne(any())).thenReturn(legacy);
        ExamReadinessDto legacyDto = readinessService.evaluate(user, "SUBJECT2");
        assertThat(legacyDto.getChecks()).hasSize(6);
        assertThat(legacyDto.getChecks()).filteredOn(c -> "PERMIT_VALIDITY".equals(c.getKey()))
                .singleElement().satisfies(c -> {
                    assertThat(c.getStatus()).isEqualTo("PASS");
                    assertThat(c.getDetail()).contains("12123");
                });

        // 2. Expiring within 90 days -> WARN
        SysStudent expiring = student(11L, 501L, 10L, 2);
        expiring.setLearningPermitIssueDate(TODAY.minusYears(3).plusDays(45));
        expiring.setLearningPermitExpireDate(TODAY.plusDays(45));
        when(studentMapper.selectOne(any())).thenReturn(expiring);
        ExamReadinessDto warnDto = readinessService.evaluate(user, "SUBJECT2");
        assertThat(warnDto.getPermitDaysRemaining()).isEqualTo(45);
        assertThat(warnDto.getLearningPermitExpireDate()).isEqualTo(TODAY.plusDays(45));
        assertThat(warnDto.isReadyToSubmit()).isTrue();
        assertThat(warnDto.getOverallLevel()).isEqualTo("ADVISORY");
        assertThat(warnDto.getChecks()).filteredOn(c -> "PERMIT_VALIDITY".equals(c.getKey()))
                .singleElement().satisfies(c -> assertThat(c.getStatus()).isEqualTo("WARN"));

        // 3. Expired permit -> BLOCK in readiness AND rejected in create()
        SysStudent expired = student(11L, 501L, 10L, 2);
        expired.setLearningPermitIssueDate(TODAY.minusYears(3).minusDays(2));
        expired.setLearningPermitExpireDate(TODAY.minusDays(2));
        when(studentMapper.selectOne(any())).thenReturn(expired);

        ExamReadinessDto expiredDto = readinessService.evaluate(user, "SUBJECT2");
        assertThat(expiredDto.isReadyToSubmit()).isFalse();
        assertThat(expiredDto.getOverallLevel()).isEqualTo("BLOCKED");
        assertThat(expiredDto.getPermitDaysRemaining()).isEqualTo(-2);
        assertThat(expiredDto.getChecks()).filteredOn(c -> "PERMIT_VALIDITY".equals(c.getKey()))
                .singleElement().satisfies(c -> assertThat(c.getStatus()).isEqualTo("BLOCK"));

        ExamRegistrationController.RegBody body = regBody(33L, "SUBJECT2");
        assertThatThrownBy(() -> commandService.create(user, body))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("有效期");
        verify(registrationMapper, never()).insert(any());
    }

    @Test
    void fiveAttemptLimitWarnsAt4BlocksAt5ForPracticalSubjectsAndDoesNotCapTheoryOrAllowWithdrawn() {
        SecurityUser user = new SecurityUser(502L, "stu2", "", Roles.STUDENT, 10L, true);
        SysStudent st = student(12L, 502L, 10L, 2);
        st.setLearningPermitIssueDate(TODAY.minusMonths(3));
        st.setLearningPermitExpireDate(TODAY.plusYears(2).plusMonths(9));
        when(studentMapper.selectOne(any())).thenReturn(st);
        when(trainingMapper.selectList(any())).thenReturn(List.of(training("SUBJECT2", new BigDecimal("20.0"))));

        // 4 old failures -> WARN (remaining 1)
        List<BizExamRegistration> fourFails = List.of(
                failedReg("SUBJECT2", TODAY.minusDays(90)),
                failedReg("SUBJECT2", TODAY.minusDays(70)),
                failedReg("SUBJECT2", TODAY.minusDays(50)),
                failedReg("SUBJECT2", TODAY.minusDays(20)));
        when(registrationMapper.selectList(any())).thenReturn(fourFails);

        ExamReadinessDto warn4 = readinessService.evaluate(user, "SUBJECT2");
        assertThat(warn4.getSubjectAttemptsUsed()).isEqualTo(4);
        assertThat(warn4.getSubjectAttemptsLimit()).isEqualTo(5);
        assertThat(warn4.getSubjectAttemptsRemaining()).isEqualTo(1);
        assertThat(warn4.isReadyToSubmit()).isTrue();
        assertThat(warn4.getChecks()).filteredOn(c -> "FIVE_ATTEMPT_LIMIT".equals(c.getKey()))
                .singleElement().satisfies(c -> assertThat(c.getStatus()).isEqualTo("WARN"));

        // 5 failures -> BLOCK in readiness AND create()
        List<BizExamRegistration> fiveFails = List.of(
                failedReg("SUBJECT2", TODAY.minusDays(120)),
                failedReg("SUBJECT2", TODAY.minusDays(90)),
                failedReg("SUBJECT2", TODAY.minusDays(70)),
                failedReg("SUBJECT2", TODAY.minusDays(50)),
                failedReg("SUBJECT2", TODAY.minusDays(20)));
        when(registrationMapper.selectList(any())).thenReturn(fiveFails);
        when(registrationMapper.selectCount(any())).thenReturn(5L);

        ExamReadinessDto block5 = readinessService.evaluate(user, "SUBJECT2");
        assertThat(block5.getSubjectAttemptsUsed()).isEqualTo(5);
        assertThat(block5.getSubjectAttemptsRemaining()).isZero();
        assertThat(block5.isReadyToSubmit()).isFalse();
        assertThat(block5.getChecks()).filteredOn(c -> "FIVE_ATTEMPT_LIMIT".equals(c.getKey()))
                .singleElement().satisfies(c -> assertThat(c.getStatus()).isEqualTo("BLOCK"));

        assertThatThrownBy(() -> commandService.create(user, regBody(33L, "SUBJECT2")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("5 次");

        // SUBJECT4 (theory) with 6 failures -> PASS on FIVE_ATTEMPT_LIMIT
        st.setLearningStage(4);
        when(registrationMapper.selectList(any())).thenReturn(List.of(
                failedReg("SUBJECT4", TODAY.minusDays(120)),
                failedReg("SUBJECT4", TODAY.minusDays(100)),
                failedReg("SUBJECT4", TODAY.minusDays(80)),
                failedReg("SUBJECT4", TODAY.minusDays(60)),
                failedReg("SUBJECT4", TODAY.minusDays(40)),
                failedReg("SUBJECT4", TODAY.minusDays(20))));
        when(mockExamMapper.selectList(any())).thenReturn(List.of(mockExam(4, 96), mockExam(4, 94)));
        ExamReadinessDto sub4 = readinessService.evaluate(user, "SUBJECT4");
        assertThat(sub4.getChecks()).filteredOn(c -> "FIVE_ATTEMPT_LIMIT".equals(c.getKey()))
                .singleElement().satisfies(c -> assertThat(c.getStatus()).isEqualTo("PASS"));

        // Withdrawn student blocked in both readiness and create()
        st.setWithdrawStatus("WITHDRAWN");
        ExamReadinessDto withdrawnDto = readinessService.evaluate(user, "SUBJECT4");
        assertThat(withdrawnDto.isReadyToSubmit()).isFalse();
        assertThatThrownBy(() -> commandService.create(user, regBody(33L, "SUBJECT4")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("退学");
    }

    @Test
    void configurableSchoolHoursSoftWarnVsStrictBlockAndPolicyController() throws Exception {
        SecurityUser studentUser = new SecurityUser(503L, "stu3", "", Roles.STUDENT, 10L, true);
        SysStudent st = student(13L, 503L, 10L, 2);
        when(studentMapper.selectOne(any())).thenReturn(st);
        when(registrationMapper.selectList(any())).thenReturn(List.of());
        when(registrationMapper.selectCount(any())).thenReturn(0L);
        when(trainingMapper.selectList(any())).thenReturn(List.of(training("SUBJECT2", new BigDecimal("8.0"))));

        // Strict OFF -> WARN, create allowed
        SysSchool softSchool = new SysSchool();
        softSchool.setId(10L);
        softSchool.setName("阳光驾校");
        softSchool.setMinHoursSubject2(new BigDecimal("12.0"));
        softSchool.setStrictHoursEnforcement(0);
        when(schoolMapper.selectById(10L)).thenReturn(softSchool);

        ExamReadinessDto softDto = readinessService.evaluate(studentUser, "SUBJECT2");
        assertThat(softDto.getRequiredHours()).isEqualByComparingTo("12.0");
        assertThat(softDto.getCompletedHours()).isEqualByComparingTo("8.0");
        assertThat(softDto.getStrictHoursEnforced()).isFalse();
        assertThat(softDto.isReadyToSubmit()).isTrue();
        assertThat(softDto.getChecks()).filteredOn(c -> "PREPARATION_EVIDENCE".equals(c.getKey()))
                .singleElement().satisfies(c -> assertThat(c.getStatus()).isEqualTo("WARN"));

        // Strict ON -> BLOCK in readiness AND rejected in create()
        softSchool.setStrictHoursEnforcement(1);
        ExamReadinessDto strictDto = readinessService.evaluate(studentUser, "SUBJECT2");
        assertThat(strictDto.getStrictHoursEnforced()).isTrue();
        assertThat(strictDto.isReadyToSubmit()).isFalse();
        assertThat(strictDto.getChecks()).filteredOn(c -> "PREPARATION_EVIDENCE".equals(c.getKey()))
                .singleElement().satisfies(c -> assertThat(c.getStatus()).isEqualTo("BLOCK"));

        assertThatThrownBy(() -> commandService.create(studentUser, regBody(33L, "SUBJECT2")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("学时");

        // Controller GET/PUT + @AuditLog + cross-school isolation
        Method putMethod = SchoolExamPolicyController.class.getMethod(
                "updatePolicy", Long.class, SchoolExamPolicyRequest.class);
        assertThat(putMethod.isAnnotationPresent(AuditLog.class)).isTrue();

        SchoolExamPolicyController controller = new SchoolExamPolicyController(schoolMapper, policyProperties);
        SecurityUser schoolUser = new SecurityUser(40L, "school10", "", Roles.SCHOOL, 10L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(schoolUser, null, schoolUser.getAuthorities()));

        R<SchoolExamPolicyVO> getRes = controller.getPolicy(null);
        assertThat(getRes.getCode()).isZero();
        assertThat(getRes.getData().getEffectiveMinHoursSubject2()).isEqualByComparingTo("12.0");
        assertThat(getRes.getData().getEffectiveMinHoursSubject3()).isEqualByComparingTo("24.0");
        assertThat(getRes.getData().isStrictHoursEnforcement()).isTrue();

        SchoolExamPolicyRequest updateReq = new SchoolExamPolicyRequest();
        updateReq.setMinHoursSubject2(new BigDecimal("14.0"));
        updateReq.setMinHoursSubject3(new BigDecimal("20.0"));
        updateReq.setStrictHoursEnforcement(false);
        assertThatThrownBy(() -> controller.updatePolicy(99L, updateReq))
                .isInstanceOf(BusinessException.class);

        when(schoolMapper.update(isNull(), any())).thenReturn(1);
        R<SchoolExamPolicyVO> putRes = controller.updatePolicy(null, updateReq);
        assertThat(putRes.getCode()).isZero();
        assertThat(putRes.getData().getEffectiveMinHoursSubject2()).isEqualByComparingTo("14.0");
        assertThat(putRes.getData().getEffectiveMinHoursSubject3()).isEqualByComparingTo("20.0");
        assertThat(putRes.getData().isStrictHoursEnforcement()).isFalse();
    }

    @Test
    void scheduledMonitorEmitsPermitAttemptAndVehicleExpiryAlertsWithDedupKeys() {
        AlertProperties alertProps = new AlertProperties();
        alertProps.setEnabled(true);
        alertProps.setScheduledScanEnabled(true);
        AlertNotificationService alertService = mock(AlertNotificationService.class);

        AlertScheduledMonitor monitor = new AlertScheduledMonitor(
                alertProps,
                coachMapper,
                mock(CoachStudentDetailCollector.class),
                mock(CoachStudentMonitorEngine.class),
                alertService,
                null,
                studentMapper,
                userMapper,
                schoolMapper,
                vehicleMapper,
                registrationMapper,
                policyProperties,
                FIXED_CLOCK);

        // 1. Learning permit expiring in 20 days -> HIGH alert to student & coach
        SysStudent urgentStu = student(71L, 701L, 10L, 2);
        urgentStu.setCoachId(201L);
        urgentStu.setLearningPermitIssueDate(TODAY.minusYears(3).plusDays(20));
        urgentStu.setLearningPermitExpireDate(TODAY.plusDays(20));
        when(studentMapper.selectList(any())).thenReturn(List.of(urgentStu));

        SysCoach coach = new SysCoach();
        coach.setId(201L);
        coach.setSchoolId(10L);
        coach.setUserId(801L);
        when(coachMapper.selectById(201L)).thenReturn(coach);

        monitor.scanLearningPermitExpirations();

        ArgumentCaptor<AlertNotificationService.SystemAlertCommand> permitCaptor =
                ArgumentCaptor.forClass(AlertNotificationService.SystemAlertCommand.class);
        verify(alertService, times(2)).emitSystemAlert(permitCaptor.capture());
        List<AlertNotificationService.SystemAlertCommand> permitAlerts = permitCaptor.getAllValues();
        assertThat(permitAlerts).extracting(AlertNotificationService.SystemAlertCommand::recipientUserId)
                .containsExactlyInAnyOrder(701L, 801L);
        assertThat(permitAlerts).allMatch(cmd -> cmd.dedupKey().startsWith("PERMIT_EXPIRE:S71:URGENT_30D"));
        assertThat(permitAlerts).allMatch(cmd -> AlertNotificationService.SEVERITY_HIGH.equals(cmd.severity()));

        // 2. 4th practical failure risk alert
        clearInvocations(alertService);
        when(registrationMapper.selectList(any())).thenReturn(List.of(
                failedRegForStudent(71L, 10L, "SUBJECT2", TODAY.minusDays(80)),
                failedRegForStudent(71L, 10L, "SUBJECT2", TODAY.minusDays(60)),
                failedRegForStudent(71L, 10L, "SUBJECT2", TODAY.minusDays(40)),
                failedRegForStudent(71L, 10L, "SUBJECT2", TODAY.minusDays(15))));
        when(studentMapper.selectById(71L)).thenReturn(urgentStu);

        monitor.scanPracticalAttemptRisks();

        ArgumentCaptor<AlertNotificationService.SystemAlertCommand> attemptCaptor =
                ArgumentCaptor.forClass(AlertNotificationService.SystemAlertCommand.class);
        verify(alertService, times(2)).emitSystemAlert(attemptCaptor.capture());
        assertThat(attemptCaptor.getAllValues())
                .allMatch(cmd -> cmd.dedupKey().startsWith("ATTEMPT_LIMIT:S71:SUBJECT2:LAST_ATTEMPT"));

        // 3. Vehicle inspection & insurance expiring within 30 days -> school alert to /app/teaching-ops
        clearInvocations(alertService);
        BizVehicle vehicle = new BizVehicle();
        vehicle.setId(55L);
        vehicle.setSchoolId(10L);
        vehicle.setPlateNo("鄂A8899学");
        vehicle.setStatus("AVAILABLE");
        vehicle.setInspectionExpireDate(TODAY.plusDays(15));
        vehicle.setInsuranceExpireDate(TODAY.plusDays(5));
        when(vehicleMapper.selectList(any())).thenReturn(List.of(vehicle));

        SysSchool school = new SysSchool();
        school.setId(10L);
        school.setUserId(901L);
        school.setName("阳光驾校");
        when(schoolMapper.selectById(10L)).thenReturn(school);

        monitor.scanVehicleExpirations();

        ArgumentCaptor<AlertNotificationService.SystemAlertCommand> vehCaptor =
                ArgumentCaptor.forClass(AlertNotificationService.SystemAlertCommand.class);
        verify(alertService, times(2)).emitSystemAlert(vehCaptor.capture());
        assertThat(vehCaptor.getAllValues()).extracting(AlertNotificationService.SystemAlertCommand::dedupKey)
                .containsExactlyInAnyOrder(
                        "VEHICLE_EXPIRE:V55:INSPECTION:" + TODAY.plusDays(15),
                        "VEHICLE_EXPIRE:V55:INSURANCE:" + TODAY.plusDays(5));
        assertThat(vehCaptor.getAllValues())
                .allMatch(cmd -> "/app/teaching-ops".equals(cmd.actionPath()) && Long.valueOf(901L).equals(cmd.recipientUserId()));
    }

    private static SysStudent student(Long id, Long userId, Long schoolId, Integer stage) {
        SysStudent st = new SysStudent();
        st.setId(id);
        st.setUserId(userId);
        st.setSchoolId(schoolId);
        st.setLearningStage(stage);
        return st;
    }

    private static BizTraining training(String subjectType, BigDecimal hours) {
        BizTraining t = new BizTraining();
        t.setSubjectType(subjectType);
        t.setDurationHours(hours);
        return t;
    }

    private static BizMockExam mockExam(int subject, int score) {
        BizMockExam m = new BizMockExam();
        m.setSubject(subject);
        m.setScore(score);
        m.setCreateTime(LocalDateTime.of(2026, 12, 20, 10, 0));
        return m;
    }

    private static BizExamRegistration failedReg(String subject, LocalDate date) {
        return failedRegForStudent(12L, 10L, subject, date);
    }

    private static BizExamRegistration failedRegForStudent(Long studentId, Long schoolId, String subject, LocalDate date) {
        BizExamRegistration r = new BizExamRegistration();
        r.setStudentId(studentId);
        r.setSchoolId(schoolId);
        r.setExamSubject(subject);
        r.setStatus("FAILED");
        r.setExamDate(date);
        return r;
    }

    private static ExamRegistrationController.RegBody regBody(Long venueId, String subject) {
        ExamRegistrationController.RegBody body = new ExamRegistrationController.RegBody();
        body.setVenueId(venueId);
        body.setExamSubject(subject);
        body.setExamDate(TODAY.plusDays(5));
        return body;
    }
}
