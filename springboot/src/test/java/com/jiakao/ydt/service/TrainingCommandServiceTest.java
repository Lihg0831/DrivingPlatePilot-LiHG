package com.jiakao.ydt.service;

import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.controller.TrainingController;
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
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * SPEC-02B FR-2B-02 / AC-2B-03: TrainingCommandService unit & transaction boundary tests.
 */
class TrainingCommandServiceTest {

    private BizTrainingMapper trainingMapper;
    private SysStudentMapper studentMapper;
    private SysCoachMapper coachMapper;
    private BizAppointmentMapper appointmentMapper;
    private TrainingCommandService service;

    @BeforeEach
    void setUp() {
        trainingMapper = mock(BizTrainingMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        appointmentMapper = mock(BizAppointmentMapper.class);
        service = new TrainingCommandService(trainingMapper, studentMapper, coachMapper, appointmentMapper);
    }

    @Test
    void transactionalAnnotationLivesOnServiceNotController() throws NoSuchMethodException {
        Method svcCreate = TrainingCommandService.class.getMethod("create", SecurityUser.class, TrainingController.TrainingBody.class);
        assertThat(svcCreate.isAnnotationPresent(Transactional.class)).isTrue();

        Method ctrlCreate = TrainingController.class.getMethod("create", TrainingController.TrainingBody.class);
        assertThat(ctrlCreate.isAnnotationPresent(Transactional.class)).isFalse();
    }

    @Test
    void createEnforcesCoachStudentOwnershipAndDuplicateAppointmentGuard() {
        SecurityUser coachUser = new SecurityUser(701L, "coach", "", Roles.COACH, 10L, true);
        SysCoach coach = new SysCoach();
        coach.setId(20L);
        coach.setUserId(701L);
        coach.setSchoolId(10L);
        when(coachMapper.selectOne(any())).thenReturn(coach);
        when(coachMapper.selectById(20L)).thenReturn(coach);

        // Student assigned to another coach -> rejected
        SysStudent otherCoachStudent = new SysStudent();
        otherCoachStudent.setId(2L);
        otherCoachStudent.setSchoolId(10L);
        otherCoachStudent.setCoachId(99L);
        when(studentMapper.selectById(2L)).thenReturn(otherCoachStudent);

        TrainingController.TrainingBody wrongStudent = validBody(2L, null);
        assertThatThrownBy(() -> service.create(coachUser, wrongStudent))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("本人名下学员");

        // Owned student with duplicate training for appointment -> rejected
        SysStudent ownedStudent = new SysStudent();
        ownedStudent.setId(1L);
        ownedStudent.setSchoolId(10L);
        ownedStudent.setCoachId(20L);
        when(studentMapper.selectById(1L)).thenReturn(ownedStudent);

        BizAppointment appt = new BizAppointment();
        appt.setId(9L);
        appt.setSchoolId(10L);
        appt.setStudentId(1L);
        appt.setCoachId(20L);
        appt.setStatus("COMPLETED");
        when(appointmentMapper.selectByIdForUpdate(9L)).thenReturn(appt);
        when(trainingMapper.selectOne(any())).thenReturn(new BizTraining());

        assertThatThrownBy(() -> service.create(coachUser, validBody(1L, 9L)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已登记培训");

        // Fresh appointment -> inserts with server-derived coachId and schoolId
        when(trainingMapper.selectOne(any())).thenReturn(null);
        when(trainingMapper.insert(any())).thenReturn(1);
        TrainingController.TrainingBody body = validBody(1L, 9L);
        body.setCoachId(999L); // spoofed coachId must be ignored for COACH role
        service.create(coachUser, body);

        ArgumentCaptor<BizTraining> captor = ArgumentCaptor.forClass(BizTraining.class);
        verify(trainingMapper).insert(captor.capture());
        assertThat(captor.getValue().getCoachId()).isEqualTo(20L);
        assertThat(captor.getValue().getSchoolId()).isEqualTo(10L);
    }

    private TrainingController.TrainingBody validBody(Long studentId, Long appointmentId) {
        TrainingController.TrainingBody body = new TrainingController.TrainingBody();
        body.setAppointmentId(appointmentId);
        body.setStudentId(studentId);
        body.setCoachId(20L);
        body.setSubjectType("SUBJECT2");
        body.setTrainingDate(LocalDate.now());
        body.setCheckInTime(LocalDateTime.now().minusMinutes(5));
        body.setDurationHours(new BigDecimal("2.0"));
        body.setScore(90);
        return body;
    }
}
