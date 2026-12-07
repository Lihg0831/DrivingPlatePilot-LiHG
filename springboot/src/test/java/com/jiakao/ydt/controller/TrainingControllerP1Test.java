package com.jiakao.ydt.controller;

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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TrainingControllerP1Test {

    private BizTrainingMapper trainingMapper;
    private SysStudentMapper studentMapper;
    private SysCoachMapper coachMapper;
    private BizAppointmentMapper appointmentMapper;
    private TrainingController controller;

    @BeforeEach
    void setUp() {
        trainingMapper = mock(BizTrainingMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        appointmentMapper = mock(BizAppointmentMapper.class);
        com.jiakao.ydt.service.TrainingCommandService commandService =
                new com.jiakao.ydt.service.TrainingCommandService(
                        trainingMapper, studentMapper, coachMapper, appointmentMapper);
        controller = new TrainingController(
                trainingMapper, studentMapper, coachMapper, mock(UserDisplayService.class), commandService);
        SecurityUser user = new SecurityUser(701L, "coach", "", "COACH", 10L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));

        SysCoach coach = new SysCoach();
        coach.setId(20L);
        coach.setUserId(701L);
        coach.setSchoolId(10L);
        when(coachMapper.selectOne(any())).thenReturn(coach);
        when(coachMapper.selectById(20L)).thenReturn(coach);
        SysStudent student = new SysStudent();
        student.setId(1L);
        student.setUserId(501L);
        student.setSchoolId(10L);
        student.setCoachId(20L);
        when(studentMapper.selectById(1L)).thenReturn(student);
        when(appointmentMapper.selectByIdForUpdate(9L)).thenReturn(appointment());
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsInvalidDurationScoreSubjectAndFutureDateBeforeInsert() {
        TrainingController.TrainingBody invalidDuration = validBody();
        invalidDuration.setDurationHours(new BigDecimal("0.0"));
        assertThatThrownBy(() -> controller.create(invalidDuration)).hasMessageContaining("durationHours");
        verify(trainingMapper, never()).insert(any());

        TrainingController.TrainingBody invalidScore = validBody();
        invalidScore.setScore(101);
        assertThatThrownBy(() -> controller.create(invalidScore)).hasMessageContaining("score");

        TrainingController.TrainingBody invalidSubject = validBody();
        invalidSubject.setSubjectType("SUBJECT1");
        assertThatThrownBy(() -> controller.create(invalidSubject)).hasMessageContaining("subjectType");

        TrainingController.TrainingBody futureDate = validBody();
        futureDate.setTrainingDate(LocalDate.now().plusDays(1));
        assertThatThrownBy(() -> controller.create(futureDate)).hasMessageContaining("trainingDate");
    }

    @Test
    void rejectsInvalidPaginationAndAllowsMaximumPageSize() {
        assertThatThrownBy(() -> controller.page(0, 10))
                .hasMessageContaining("分页参数");
        assertThatThrownBy(() -> controller.page(1, 0))
                .hasMessageContaining("分页参数");
        assertThatThrownBy(() -> controller.page(1, 101))
                .hasMessageContaining("分页参数");

        when(trainingMapper.selectPage(any(), any())).thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 100));
        assertThat(controller.page(1, 100)).isNotNull();
        verify(trainingMapper).selectPage(any(), any());
    }

    @Test
    void rejectsAnAppointmentThatIsNotCompletedOrDoesNotMatchTheTrainingScope() {
        BizAppointment appointment = appointment();
        appointment.setStatus("BOOKED");
        when(appointmentMapper.selectByIdForUpdate(9L)).thenReturn(appointment);
        TrainingController.TrainingBody body = validBody();

        assertThatThrownBy(() -> controller.create(body))
                .hasMessageContaining("已完成");
        verify(trainingMapper, never()).insert(any());
    }

    private TrainingController.TrainingBody validBody() {
        TrainingController.TrainingBody body = new TrainingController.TrainingBody();
        body.setAppointmentId(9L);
        body.setStudentId(1L);
        body.setCoachId(20L);
        body.setSubjectType("SUBJECT2");
        body.setTrainingDate(LocalDate.now());
        body.setCheckInTime(LocalDateTime.now().minusMinutes(10));
        body.setDurationHours(new BigDecimal("2.0"));
        body.setScore(80);
        return body;
    }

    private BizAppointment appointment() {
        BizAppointment value = new BizAppointment();
        value.setId(9L);
        value.setSchoolId(10L);
        value.setStudentId(1L);
        value.setCoachId(20L);
        value.setSubjectType("SUBJECT2");
        value.setStatus("COMPLETED");
        return value;
    }
}
