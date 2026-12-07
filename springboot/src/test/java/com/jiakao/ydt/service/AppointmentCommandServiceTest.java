package com.jiakao.ydt.service;

import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.IntegrationProperties;
import com.jiakao.ydt.controller.AppointmentController;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * SPEC-02B FR-2B-02 / AC-2B-03: AppointmentCommandService unit & transaction boundary tests.
 */
class AppointmentCommandServiceTest {

    private BizAppointmentMapper appointmentMapper;
    private SysStudentMapper studentMapper;
    private SysCoachMapper coachMapper;
    private BizTrainingMapper trainingMapper;
    private IntegrationProperties integrationProperties;
    private AppointmentCommandService service;

    @BeforeEach
    void setUp() {
        appointmentMapper = mock(BizAppointmentMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        trainingMapper = mock(BizTrainingMapper.class);
        integrationProperties = new IntegrationProperties();
        service = new AppointmentCommandService(
                appointmentMapper, studentMapper, coachMapper, trainingMapper, integrationProperties);
    }

    @Test
    void transactionalAnnotationLivesOnServiceNotController() throws NoSuchMethodException {
        Method svcCreate = AppointmentCommandService.class.getMethod("create", SecurityUser.class, AppointmentController.ApptBody.class);
        Method svcStatus = AppointmentCommandService.class.getMethod("updateStatus", SecurityUser.class, Long.class, String.class);
        assertThat(svcCreate.isAnnotationPresent(Transactional.class)).isTrue();
        assertThat(svcStatus.isAnnotationPresent(Transactional.class)).isTrue();

        Method ctrlCreate = AppointmentController.class.getMethod("create", AppointmentController.ApptBody.class);
        Method ctrlStatus = AppointmentController.class.getMethod("status", Long.class, String.class);
        assertThat(ctrlCreate.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(ctrlStatus.isAnnotationPresent(Transactional.class)).isFalse();
    }

    @Test
    void createRejectsCrossSchoolCoachAndBookingConflictAndDerivesScopeFromServer() {
        SecurityUser studentUser = new SecurityUser(501L, "student", "", Roles.STUDENT, 10L, true);
        SysStudent student = new SysStudent();
        student.setId(1L);
        student.setUserId(501L);
        student.setSchoolId(10L);
        when(studentMapper.selectOne(any())).thenReturn(student);

        SysCoach otherSchoolCoach = new SysCoach();
        otherSchoolCoach.setId(99L);
        otherSchoolCoach.setSchoolId(20L);
        when(coachMapper.selectById(99L)).thenReturn(otherSchoolCoach);

        AppointmentController.ApptBody crossSchool = validBody(99L);
        assertThatThrownBy(() -> service.create(studentUser, crossSchool))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不属于本驾校");

        SysCoach validCoach = new SysCoach();
        validCoach.setId(20L);
        validCoach.setSchoolId(10L);
        when(coachMapper.selectById(20L)).thenReturn(validCoach);

        // Conflict triggers rejection
        BizAppointment existing = new BizAppointment();
        existing.setId(88L);
        when(appointmentMapper.selectList(any())).thenReturn(List.of(existing));
        assertThatThrownBy(() -> service.create(studentUser, validBody(20L)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("时间冲突");

        // No conflict -> inserts BOOKED appointment with server schoolId and studentId
        when(appointmentMapper.selectList(any())).thenReturn(List.of());
        when(appointmentMapper.insert(any())).thenReturn(1);
        service.create(studentUser, validBody(20L));

        ArgumentCaptor<BizAppointment> captor = ArgumentCaptor.forClass(BizAppointment.class);
        verify(appointmentMapper).insert(captor.capture());
        assertThat(captor.getValue().getSchoolId()).isEqualTo(10L);
        assertThat(captor.getValue().getStudentId()).isEqualTo(1L);
        assertThat(captor.getValue().getStatus()).isEqualTo("BOOKED");
    }

    @Test
    void updateStatusEnforcesOwnershipStateMachineAndAtomicTrainingCreation() {
        BizAppointment appt = new BizAppointment();
        appt.setId(9L);
        appt.setSchoolId(10L);
        appt.setStudentId(1L);
        appt.setCoachId(20L);
        appt.setSubjectType("SUBJECT2");
        appt.setAppointmentTime(LocalDateTime.now().minusHours(1));
        appt.setStatus("BOOKED");
        when(appointmentMapper.selectByIdForUpdate(9L)).thenReturn(appt);

        SecurityUser otherSchool = new SecurityUser(2L, "school2", "", Roles.SCHOOL, 99L, true);
        assertThatThrownBy(() -> service.updateStatus(otherSchool, 9L, "COMPLETED"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无权限");

        SecurityUser otherCoach = new SecurityUser(3L, "coach2", "", Roles.COACH, 10L, true);
        SysCoach coachEntity = new SysCoach();
        coachEntity.setId(21L);
        when(coachMapper.selectOne(any())).thenReturn(coachEntity);
        assertThatThrownBy(() -> service.updateStatus(otherCoach, 9L, "COMPLETED"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无权限");

        SecurityUser admin = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        when(appointmentMapper.updateById(any())).thenReturn(1);
        when(trainingMapper.selectOne(any())).thenReturn(null);
        when(trainingMapper.insert(any())).thenReturn(1);

        service.updateStatus(admin, 9L, "COMPLETED");
        verify(trainingMapper).insert(any(BizTraining.class));

        // Illegal transition COMPLETED -> BOOKED
        appt.setStatus("COMPLETED");
        assertThatThrownBy(() -> service.updateStatus(admin, 9L, "BOOKED"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("非法状态流转");
    }

    private AppointmentController.ApptBody validBody(Long coachId) {
        AppointmentController.ApptBody body = new AppointmentController.ApptBody();
        body.setCoachId(coachId);
        body.setSubjectType("SUBJECT2");
        body.setAppointmentTime(LocalDateTime.now().plusDays(1));
        return body;
    }
}
