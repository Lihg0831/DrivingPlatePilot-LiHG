package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.jiakao.ydt.ai.chatagent.HomeChatToolContext;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.IntegrationProperties;
import com.jiakao.ydt.controller.AppointmentController;
import com.jiakao.ydt.copilot.config.CopilotActionProperties;
import com.jiakao.ydt.copilot.dto.AiActionCardVO;
import com.jiakao.ydt.copilot.service.HomeChatActionCardDeriver;
import com.jiakao.ydt.dto.AvailableSlotVO;
import com.jiakao.ydt.dto.CoachLeaveRequest;
import com.jiakao.ydt.dto.CoachLeaveReviewRequest;
import com.jiakao.ydt.dto.CoachScheduleSlotRequest;
import com.jiakao.ydt.dto.VehicleSaveRequest;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizCoachLeave;
import com.jiakao.ydt.entity.BizCoachSchedule;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.BizVehicle;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizCoachLeaveMapper;
import com.jiakao.ydt.mapper.BizCoachScheduleMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.BizVehicleMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Method;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 预约 SQL 区间防重叠、教练周排班请假、空闲时段、教练车台账与 AI Copilot 联动单元测试（AC-S2-06..08）。
 */
class AppointmentOverlapScheduleVehicleTest {

    private BizAppointmentMapper appointmentMapper;
    private SysStudentMapper studentMapper;
    private SysCoachMapper coachMapper;
    private SysSchoolMapper schoolMapper;
    private SysUserMapper userMapper;
    private BizTrainingMapper trainingMapper;
    private BizCoachScheduleMapper scheduleMapper;
    private BizCoachLeaveMapper leaveMapper;
    private BizVehicleMapper vehicleMapper;
    private AlertNotificationService alertService;

    private CoachScheduleService coachScheduleService;
    private VehicleService vehicleService;
    private AppointmentCommandService appointmentCommandService;

    @BeforeAll
    static void initMybatisTables() {
        MybatisConfiguration cfg = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(cfg, "teaching-ops-test");
        assistant.setCurrentNamespace(AppointmentOverlapScheduleVehicleTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, SysCoach.class);
        TableInfoHelper.initTableInfo(assistant, SysSchool.class);
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, BizAppointment.class);
        TableInfoHelper.initTableInfo(assistant, BizTraining.class);
        TableInfoHelper.initTableInfo(assistant, BizCoachSchedule.class);
        TableInfoHelper.initTableInfo(assistant, BizCoachLeave.class);
        TableInfoHelper.initTableInfo(assistant, BizVehicle.class);
    }

    @BeforeEach
    void setUp() {
        appointmentMapper = mock(BizAppointmentMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        userMapper = mock(SysUserMapper.class);
        trainingMapper = mock(BizTrainingMapper.class);
        scheduleMapper = mock(BizCoachScheduleMapper.class);
        leaveMapper = mock(BizCoachLeaveMapper.class);
        vehicleMapper = mock(BizVehicleMapper.class);
        alertService = mock(AlertNotificationService.class);

        coachScheduleService = new CoachScheduleService(
                scheduleMapper, leaveMapper, appointmentMapper, coachMapper, studentMapper, userMapper, alertService);
        vehicleService = new VehicleService(vehicleMapper, appointmentMapper, coachMapper, studentMapper);
        appointmentCommandService = new AppointmentCommandService(
                appointmentMapper, studentMapper, coachMapper, trainingMapper,
                new IntegrationProperties(), null, coachScheduleService, vehicleService);
    }

    @Test
    void intervalOverlapLockDurationValidationAutoVehicleAndTrainingDurationAlignment() {
        LocalDateTime t08 = LocalDateTime.of(2027, 1, 10, 8, 0);
        LocalDateTime t09 = LocalDateTime.of(2027, 1, 10, 9, 0);
        LocalDateTime t10 = LocalDateTime.of(2027, 1, 10, 10, 0);
        LocalDateTime t11 = LocalDateTime.of(2027, 1, 10, 11, 0);
        LocalDateTime t12 = LocalDateTime.of(2027, 1, 10, 12, 0);
        LocalDateTime t13 = LocalDateTime.of(2027, 1, 10, 13, 0);
        LocalDateTime t14 = LocalDateTime.of(2027, 1, 10, 14, 0);

        // Half-open [start, end) boundary checks
        assertThat(AppointmentCommandService.intervalsOverlap(t10, t12, t11, t13)).isTrue();
        assertThat(AppointmentCommandService.intervalsOverlap(t10, t12, t09, t11)).isTrue();
        assertThat(AppointmentCommandService.intervalsOverlap(t10, t12, t12, t14)).isFalse();
        assertThat(AppointmentCommandService.intervalsOverlap(t10, t12, t08, t10)).isFalse();

        SecurityUser studentUser = new SecurityUser(501L, "stu", "", Roles.STUDENT, 10L, true);
        SysStudent student = new SysStudent();
        student.setId(1L);
        student.setUserId(501L);
        student.setSchoolId(10L);
        when(studentMapper.selectOne(any())).thenReturn(student);

        // Invalid durationMinutes rejected
        AppointmentController.ApptBody badDuration = new AppointmentController.ApptBody();
        badDuration.setCoachId(20L);
        badDuration.setSubjectType("SUBJECT2");
        badDuration.setAppointmentTime(LocalDateTime.now().plusDays(2).withHour(10).withMinute(0).withSecond(0).withNano(0));
        badDuration.setDurationMinutes(45);
        assertThatThrownBy(() -> appointmentCommandService.create(studentUser, badDuration))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("时长");

        // Withdrawn student rejected
        student.setWithdrawStatus("WITHDRAWN");
        AppointmentController.ApptBody normalBody = new AppointmentController.ApptBody();
        normalBody.setCoachId(20L);
        normalBody.setSubjectType("SUBJECT2");
        normalBody.setAppointmentTime(LocalDateTime.now().plusDays(2).withHour(10).withMinute(0).withSecond(0).withNano(0));
        normalBody.setDurationMinutes(90);
        assertThatThrownBy(() -> appointmentCommandService.create(studentUser, normalBody))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("退学");
        student.setWithdrawStatus(null);

        // Valid create acquires selectByIdForUpdate lock, auto-assigns coach's default AVAILABLE vehicle, saves endTime
        SysCoach coach = new SysCoach();
        coach.setId(20L);
        coach.setSchoolId(10L);
        when(coachMapper.selectByIdForUpdate(20L)).thenReturn(coach);
        when(scheduleMapper.selectList(any())).thenReturn(List.of());
        when(leaveMapper.selectList(any())).thenReturn(List.of());

        BizVehicle defaultVehicle = new BizVehicle();
        defaultVehicle.setId(501L);
        defaultVehicle.setSchoolId(10L);
        defaultVehicle.setCoachId(20L);
        defaultVehicle.setPlateNo("鄂A1234学");
        defaultVehicle.setStatus("AVAILABLE");
        when(vehicleMapper.selectList(any())).thenReturn(List.of(defaultVehicle));
        when(appointmentMapper.selectList(any())).thenReturn(List.of());
        when(appointmentMapper.insert(any())).thenReturn(1);

        appointmentCommandService.create(studentUser, normalBody);

        verify(coachMapper).selectByIdForUpdate(20L);
        ArgumentCaptor<BizAppointment> apptCaptor = ArgumentCaptor.forClass(BizAppointment.class);
        verify(appointmentMapper).insert(apptCaptor.capture());
        assertThat(apptCaptor.getValue().getDurationMinutes()).isEqualTo(90);
        assertThat(apptCaptor.getValue().getAppointmentEndTime())
                .isEqualTo(normalBody.getAppointmentTime().plusMinutes(90));
        assertThat(apptCaptor.getValue().getVehicleId()).isEqualTo(501L);

        // COMPLETED creates BizTraining with durationHours = 90/60 = 1.5
        BizAppointment booked = apptCaptor.getValue();
        booked.setId(77L);
        when(appointmentMapper.selectByIdForUpdate(77L)).thenReturn(booked);
        when(appointmentMapper.updateById(any())).thenReturn(1);
        when(trainingMapper.selectOne(any())).thenReturn(null);
        when(trainingMapper.insert(any())).thenReturn(1);

        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        appointmentCommandService.updateStatus(admin, 77L, "COMPLETED");

        ArgumentCaptor<BizTraining> trainingCaptor = ArgumentCaptor.forClass(BizTraining.class);
        verify(trainingMapper).insert(trainingCaptor.capture());
        assertThat(trainingCaptor.getValue().getDurationHours()).isEqualByComparingTo("1.5");

        // UserDisplayService fills vehiclePlateNo
        UserDisplayService displayService = new UserDisplayService(
                studentMapper, coachMapper, userMapper, mock(BizExamVenueMapper.class), vehicleMapper);
        when(studentMapper.selectList(any())).thenReturn(List.of());
        when(coachMapper.selectList(any())).thenReturn(List.of());
        when(vehicleMapper.selectList(any())).thenReturn(List.of(defaultVehicle));
        displayService.fillAppointmentParties(List.of(booked));
        assertThat(booked.getVehiclePlateNo()).isEqualTo("鄂A1234学");
    }

    @Test
    void coachScheduleEnforcementLeaveReviewAlertsAndAvailableSlots() throws Exception {
        Method replaceMethod = CoachScheduleService.class.getMethod(
                "replaceSchedules", SecurityUser.class, Long.class, List.class);
        Method reviewMethod = CoachScheduleService.class.getMethod(
                "reviewLeave", SecurityUser.class, Long.class, CoachLeaveReviewRequest.class);
        assertThat(replaceMethod.isAnnotationPresent(AuditLog.class)).isTrue();
        assertThat(reviewMethod.isAnnotationPresent(AuditLog.class)).isTrue();

        SysCoach coach = new SysCoach();
        coach.setId(20L);
        coach.setSchoolId(10L);
        coach.setUserId(200L);
        when(coachMapper.selectById(20L)).thenReturn(coach);
        when(coachMapper.selectOne(any())).thenReturn(coach);

        // Overlapping schedule slots on same day rejected
        SecurityUser schoolUser = new SecurityUser(4L, "school1", "", Roles.SCHOOL, 10L, true);
        CoachScheduleSlotRequest s1 = slotReq(1, LocalTime.of(8, 0), LocalTime.of(12, 0), 120);
        CoachScheduleSlotRequest s2 = slotReq(1, LocalTime.of(11, 0), LocalTime.of(14, 0), 120);
        assertThatThrownBy(() -> coachScheduleService.replaceSchedules(schoolUser, 20L, List.of(s1, s2)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("重叠");

        // Coach with 0 rows allows booking; coach with Monday 08:00-12:00 blocks Monday 14:00
        LocalDate nextMonday = LocalDate.now().with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        when(leaveMapper.selectList(any())).thenReturn(List.of());
        when(scheduleMapper.selectList(any())).thenReturn(List.of());
        coachScheduleService.assertBookableByScheduleAndLeave(
                20L, nextMonday.atTime(14, 0), nextMonday.atTime(16, 0));

        BizCoachSchedule monMorning = new BizCoachSchedule();
        monMorning.setId(1L);
        monMorning.setCoachId(20L);
        monMorning.setSchoolId(10L);
        monMorning.setDayOfWeek(1);
        monMorning.setStartTime(LocalTime.of(8, 0));
        monMorning.setEndTime(LocalTime.of(12, 0));
        monMorning.setSlotMinutes(120);
        monMorning.setEnabled(1);
        when(scheduleMapper.selectList(any())).thenReturn(List.of(monMorning));

        coachScheduleService.assertBookableByScheduleAndLeave(
                20L, nextMonday.atTime(8, 0), nextMonday.atTime(10, 0));
        assertThatThrownBy(() -> coachScheduleService.assertBookableByScheduleAndLeave(
                20L, nextMonday.atTime(14, 0), nextMonday.atTime(16, 0)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("排班");

        // Approved leave blocks booking
        BizCoachLeave approvedLeave = new BizCoachLeave();
        approvedLeave.setId(9L);
        approvedLeave.setCoachId(20L);
        approvedLeave.setSchoolId(10L);
        approvedLeave.setLeaveStart(nextMonday.atTime(10, 0));
        approvedLeave.setLeaveEnd(nextMonday.atTime(12, 0));
        approvedLeave.setStatus("APPROVED");
        when(leaveMapper.selectList(any())).thenReturn(List.of(approvedLeave));

        assertThatThrownBy(() -> coachScheduleService.assertBookableByScheduleAndLeave(
                20L, nextMonday.atTime(10, 0), nextMonday.atTime(12, 0)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("请假");

        // Available slots marks booked & leave slots unavailable
        BizAppointment bookedMorning = new BizAppointment();
        bookedMorning.setId(55L);
        bookedMorning.setCoachId(20L);
        bookedMorning.setStudentId(99L);
        bookedMorning.setAppointmentTime(nextMonday.atTime(8, 0));
        bookedMorning.setDurationMinutes(120);
        bookedMorning.setAppointmentEndTime(nextMonday.atTime(10, 0));
        bookedMorning.setStatus("BOOKED");
        when(appointmentMapper.selectList(any())).thenReturn(List.of(bookedMorning));

        List<AvailableSlotVO> slots = coachScheduleService.listAvailableSlots(schoolUser, 20L, nextMonday, 120);
        assertThat(slots).hasSize(2);
        assertThat(slots.get(0).isAvailable()).isFalse();
        assertThat(slots.get(0).getUnavailableReason()).contains("约满");
        assertThat(slots.get(1).isAvailable()).isFalse();
        assertThat(slots.get(1).getUnavailableReason()).contains("请假");

        // Reviewing PENDING leave -> APPROVED counts affected appointments and sends alerts
        BizCoachLeave pendingLeave = new BizCoachLeave();
        pendingLeave.setId(12L);
        pendingLeave.setSchoolId(10L);
        pendingLeave.setCoachId(20L);
        pendingLeave.setLeaveStart(nextMonday.atTime(8, 0));
        pendingLeave.setLeaveEnd(nextMonday.atTime(12, 0));
        pendingLeave.setStatus("PENDING");
        when(leaveMapper.selectById(12L)).thenReturn(pendingLeave);

        SysStudent affectedStudent = new SysStudent();
        affectedStudent.setId(99L);
        affectedStudent.setUserId(990L);
        affectedStudent.setSchoolId(10L);
        when(studentMapper.selectById(99L)).thenReturn(affectedStudent);

        CoachLeaveReviewRequest reviewReq = new CoachLeaveReviewRequest();
        reviewReq.setDecision("APPROVE");
        reviewReq.setReviewRemark("准假");
        CoachScheduleService.LeaveReviewResult res = coachScheduleService.reviewLeave(schoolUser, 12L, reviewReq);
        assertThat(res.leave().getStatus()).isEqualTo("APPROVED");
        assertThat(res.affectedAppointmentCount()).isEqualTo(1);
        verify(alertService).emitSystemAlert(any());
    }

    @Test
    void vehicleLedgerEnforcesUniquePlateSchoolScopeActiveAppointmentDeleteGuardAndAuditLog() throws Exception {
        for (String methodName : List.of("createVehicle", "updateVehicle", "updateStatus", "deleteVehicle")) {
            boolean annotated = java.util.Arrays.stream(VehicleService.class.getMethods())
                    .filter(m -> m.getName().equals(methodName))
                    .anyMatch(m -> m.isAnnotationPresent(AuditLog.class));
            assertThat(annotated).as("%s should carry @AuditLog", methodName).isTrue();
        }

        SecurityUser school1 = new SecurityUser(4L, "school1", "", Roles.SCHOOL, 10L, true);
        SecurityUser school2 = new SecurityUser(5L, "school2", "", Roles.SCHOOL, 20L, true);

        VehicleSaveRequest req = new VehicleSaveRequest();
        req.setPlateNo("鄂A9988学");
        req.setModelName("大众新桑塔纳");
        req.setTransmissionType("C1");

        // Duplicate plate rejected
        when(vehicleMapper.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> vehicleService.createVehicle(school1, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("车牌");

        // Valid create succeeds
        when(vehicleMapper.selectCount(any())).thenReturn(0L);
        when(vehicleMapper.insert(any())).thenReturn(1);
        BizVehicle created = vehicleService.createVehicle(school1, req);
        assertThat(created.getSchoolId()).isEqualTo(10L);
        assertThat(created.getPlateNo()).isEqualTo("鄂A9988学");
        assertThat(created.getStatus()).isEqualTo("AVAILABLE");

        // Cross-school delete rejected 403
        created.setId(88L);
        when(vehicleMapper.selectById(88L)).thenReturn(created);
        assertThatThrownBy(() -> vehicleService.deleteVehicle(school2, 88L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(403);

        // Vehicle with active appointment cannot be deleted
        when(appointmentMapper.selectCount(any())).thenReturn(2L);
        assertThatThrownBy(() -> vehicleService.deleteVehicle(school1, 88L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("预约");

        when(appointmentMapper.selectCount(any())).thenReturn(0L);
        vehicleService.deleteVehicle(school1, 88L);
        verify(vehicleMapper).deleteById(88L);
    }

    @Test
    void homeChatActionCardDeriverSkipsLeaveAndPartialIntervalOverlaps() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 26, 10, 0);
        SecurityUser studentUser = new SecurityUser(50L, "stu50", "", Roles.STUDENT, 1L, true);
        SysStudent profile = new SysStudent();
        profile.setId(500L);
        profile.setUserId(50L);
        profile.setSchoolId(1L);
        profile.setCoachId(22L);
        profile.setLearningStage(2);
        when(studentMapper.selectOne(any())).thenReturn(profile);

        SysSchool school = new SysSchool();
        school.setId(1L);
        school.setName("光谷星辰驾校");
        school.setStatus(1);
        when(schoolMapper.selectById(1L)).thenReturn(school);

        SysCoach coach = new SysCoach();
        coach.setId(22L);
        coach.setSchoolId(1L);
        coach.setUserId(1022L);
        when(coachMapper.selectList(any())).thenReturn(List.of(coach));

        SysUser coachUser = new SysUser();
        coachUser.setId(1022L);
        coachUser.setNickname("张教练");
        coachUser.setStatus(1);
        when(userMapper.selectBatchIds(any())).thenReturn(List.of(coachUser));

        // Existing appointment 09:00-11:00 on 2026-12-27 overlaps suggested 10:00-12:00!
        BizAppointment existing = new BizAppointment();
        existing.setId(901L);
        existing.setSchoolId(1L);
        existing.setCoachId(22L);
        existing.setStudentId(999L);
        existing.setAppointmentTime(LocalDateTime.of(2026, 12, 27, 9, 0));
        existing.setDurationMinutes(120);
        existing.setAppointmentEndTime(LocalDateTime.of(2026, 12, 27, 11, 0));
        existing.setStatus("BOOKED");
        when(appointmentMapper.selectList(any())).thenReturn(List.of(existing));

        // Coach has approved leave 14:00-16:00 on 2026-12-27 -> must be skipped in candidates!
        CoachScheduleService mockScheduleSvc = mock(CoachScheduleService.class);
        when(mockScheduleSvc.isIntervalBlockedByScheduleOrLeave(
                eq(22L),
                eq(LocalDateTime.of(2026, 12, 27, 14, 0)),
                eq(LocalDateTime.of(2026, 12, 27, 16, 0)))).thenReturn(true);

        HomeChatActionCardDeriver deriver = new HomeChatActionCardDeriver(
                new CopilotActionProperties(),
                studentMapper, schoolMapper, coachMapper, userMapper,
                appointmentMapper, null, null, mockScheduleSvc);

        HomeChatToolContext ctx = HomeChatToolContext.of(studentUser, now, null);
        List<AiActionCardVO> cards = deriver.derive(studentUser, "帮我约明天上午10点科二练车", null, ctx);

        assertThat(cards).hasSize(1);
        AiActionCardVO card = cards.get(0);
        assertThat(card.getHasConflict()).isTrue();
        assertThat(card.getCandidateSlots()).hasSize(3)
                .doesNotContain("2026-12-27 09:00:00", "2026-12-27 10:00:00", "2026-12-27 14:00:00");
    }

    private static CoachScheduleSlotRequest slotReq(int dow, LocalTime start, LocalTime end, int slotMinutes) {
        CoachScheduleSlotRequest req = new CoachScheduleSlotRequest();
        req.setDayOfWeek(dow);
        req.setStartTime(start);
        req.setEndTime(end);
        req.setSlotMinutes(slotMinutes);
        req.setEnabled(1);
        return req;
    }
}
