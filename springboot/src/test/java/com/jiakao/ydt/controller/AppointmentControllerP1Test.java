package com.jiakao.ydt.controller;

import com.jiakao.ydt.config.IntegrationProperties;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.service.UserDisplayService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AppointmentControllerP1Test {

    private BizAppointmentMapper appointmentMapper;
    private SysStudentMapper studentMapper;
    private SysCoachMapper coachMapper;
    private BizTrainingMapper trainingMapper;
    private AppointmentController controller;

    @BeforeEach
    void setUp() {
        appointmentMapper = mock(BizAppointmentMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        trainingMapper = mock(BizTrainingMapper.class);
        IntegrationProperties properties = new IntegrationProperties();
        com.jiakao.ydt.service.AppointmentCommandService commandService =
                new com.jiakao.ydt.service.AppointmentCommandService(
                        appointmentMapper, studentMapper, coachMapper, trainingMapper, properties);
        controller = new AppointmentController(
                appointmentMapper, studentMapper, coachMapper, mock(UserDisplayService.class), commandService);
        SecurityUser user = new SecurityUser(501L, "student", "", "STUDENT", 10L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        SysStudent student = new SysStudent();
        student.setId(1L);
        student.setUserId(501L);
        student.setSchoolId(10L);
        when(studentMapper.selectOne(any())).thenReturn(student);
        SysCoach coach = new SysCoach();
        coach.setId(20L);
        coach.setSchoolId(10L);
        when(coachMapper.selectById(20L)).thenReturn(coach);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsPastAppointmentAndUnsupportedSubjectBeforeInsert() {
        AppointmentController.ApptBody pastBody = validBody();
        pastBody.setAppointmentTime(LocalDateTime.now().minusMinutes(1));

        assertThatThrownBy(() -> controller.create(pastBody))
                .hasMessageContaining("预约时间");
        verify(appointmentMapper, never()).insert(any());

        AppointmentController.ApptBody invalidSubjectBody = validBody();
        invalidSubjectBody.setSubjectType("SUBJECT1");
        assertThatThrownBy(() -> controller.create(invalidSubjectBody))
                .hasMessageContaining("subjectType");
        verify(appointmentMapper, never()).insert(any());
    }

    @Test
    void rejectsInvalidPaginationAndAllowsMaximumPageSize() {
        assertThatThrownBy(() -> controller.page(0, 10, null))
                .hasMessageContaining("分页参数");
        assertThatThrownBy(() -> controller.page(1, 0, null))
                .hasMessageContaining("分页参数");
        assertThatThrownBy(() -> controller.page(1, 101, null))
                .hasMessageContaining("分页参数");

        when(appointmentMapper.selectPage(any(), any())).thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 100));
        assertThat(controller.page(1, 100, null)).isNotNull();
        verify(appointmentMapper).selectPage(any(), any());
    }

    @Test
    void rejectsAnActiveDuplicateForTheSameCoachAndTime() {
        AppointmentController.ApptBody body = validBody();
        BizAppointment existing = new BizAppointment();
        existing.setId(88L);
        existing.setSchoolId(10L);
        existing.setStudentId(1L);
        existing.setCoachId(20L);
        existing.setAppointmentTime(body.getAppointmentTime());
        existing.setStatus("BOOKED");
        when(appointmentMapper.selectList(any())).thenReturn(List.of(existing));

        assertThatThrownBy(() -> controller.create(body))
                .hasMessageContaining("时间冲突");
        verify(appointmentMapper, never()).insert(any());
    }

    @Test
    void doesNotSwallowAutomaticTrainingFailureWhenCompletingAnAppointment() {
        SecurityUser schoolUser = new SecurityUser(401L, "school", "", "SCHOOL", 10L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(schoolUser, null, schoolUser.getAuthorities()));

        BizAppointment appointment = new BizAppointment();
        appointment.setId(9L);
        appointment.setSchoolId(10L);
        appointment.setStudentId(1L);
        appointment.setCoachId(20L);
        appointment.setSubjectType("SUBJECT2");
        appointment.setAppointmentTime(LocalDateTime.now().minusHours(1));
        appointment.setStatus("BOOKED");
        when(appointmentMapper.selectByIdForUpdate(9L)).thenReturn(appointment);
        when(appointmentMapper.updateById(any())).thenReturn(1);
        when(trainingMapper.selectOne(any())).thenReturn(null);
        when(trainingMapper.insert(any())).thenThrow(new IllegalStateException("DB unavailable"));

        assertThatThrownBy(() -> controller.status(9L, "COMPLETED"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("培训");
    }

    @Test
    void studentCanCancelOwnBookedAppointmentButCannotCompleteIt() {
        BizAppointment appointment = new BizAppointment();
        appointment.setId(12L);
        appointment.setSchoolId(10L);
        appointment.setStudentId(1L);
        appointment.setCoachId(20L);
        appointment.setSubjectType("SUBJECT2");
        appointment.setAppointmentTime(LocalDateTime.now().plusHours(3));
        appointment.setStatus("BOOKED");
        when(appointmentMapper.selectByIdForUpdate(12L)).thenReturn(appointment);
        when(appointmentMapper.updateById(any())).thenReturn(1);

        assertThatThrownBy(() -> controller.status(12L, "COMPLETED"))
                .hasMessageContaining("学员仅可取消");

        controller.status(12L, "CANCELLED");
        assertThat(appointment.getStatus()).isEqualTo("CANCELLED");
    }

    private AppointmentController.ApptBody validBody() {
        AppointmentController.ApptBody body = new AppointmentController.ApptBody();
        body.setCoachId(20L);
        body.setSubjectType("SUBJECT2");
        body.setAppointmentTime(LocalDateTime.now().plusDays(1));
        return body;
    }
}
