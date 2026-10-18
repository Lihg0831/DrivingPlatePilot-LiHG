package com.jiakao.ydt.controller;

import com.jiakao.ydt.entity.BizEnrollment;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportControllerP1Test {

    private final BizEnrollmentMapper enrollmentMapper = mock(BizEnrollmentMapper.class);
    private final BizAppointmentMapper appointmentMapper = mock(BizAppointmentMapper.class);
    private final BizMockExamMapper mockExamMapper = mock(BizMockExamMapper.class);
    private final BizExamRegistrationMapper examRegistrationMapper = mock(BizExamRegistrationMapper.class);
    private final BizTrainingMapper trainingMapper = mock(BizTrainingMapper.class);
    private final BizQuestionMapper questionMapper = mock(BizQuestionMapper.class);
    private final SysUserMapper userMapper = mock(SysUserMapper.class);
    private final SysStudentMapper studentMapper = mock(SysStudentMapper.class);
    private final ReportController controller = new ReportController(
            enrollmentMapper, appointmentMapper, mockExamMapper, examRegistrationMapper,
            trainingMapper, questionMapper, userMapper, studentMapper);

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void refusesToQueryGlobalDataWhenSchoolScopeIsMissing() {
        authenticate(new SecurityUser(801L, "school", "", "SCHOOL", null, true));

        assertThatThrownBy(controller::dashboard)
                .hasMessageContaining("组织范围");
        verify(enrollmentMapper, never()).selectList(any());
        verify(appointmentMapper, never()).selectList(any());
    }

    @Test
    void dashboardGroupsNullStatusesAsUnknownInsteadOfThrowing() {
        authenticate(new SecurityUser(1L, "admin", "", "ADMIN", null, true));
        BizEnrollment enrollment = new BizEnrollment();
        enrollment.setStatus(null);
        when(enrollmentMapper.selectList(any())).thenReturn(List.of(enrollment));
        when(appointmentMapper.selectList(any())).thenReturn(List.of());
        when(examRegistrationMapper.selectList(any())).thenReturn(List.of());
        when(studentMapper.selectCount(any())).thenReturn(0L);
        when(mockExamMapper.selectList(any())).thenReturn(List.of());

        var result = controller.dashboard();

        assertThat(result.getData()).isNotNull();
        @SuppressWarnings("unchecked")
        var byStatus = (java.util.Map<String, Long>) result.getData().get("enrollmentByStatus");
        assertThat(byStatus).containsEntry("UNKNOWN", 1L);
    }

    @Test
    void exportEscapesFormulaCellsAndMasksSensitiveUserFields() {
        authenticate(new SecurityUser(1L, "admin", "", "ADMIN", null, true));
        SysUser user = new SysUser();
        user.setId(9L);
        user.setUsername("=HYPERLINK(\"http://evil\")");
        user.setNickname("普通用户");
        user.setPhone("13812345678");
        user.setEmail("person@example.com");
        user.setRoleCode("STUDENT");
        when(userMapper.selectList(any())).thenReturn(List.of(user));

        ResponseEntity<byte[]> response = controller.exportUsers();
        String csv = new String(response.getBody(), StandardCharsets.UTF_8);

        assertThat(csv).contains("'=HYPERLINK");
        assertThat(csv).contains("138****5678");
        assertThat(csv).contains("p****n@example.com");
        assertThat(csv).doesNotContain("13812345678", "person@example.com");
    }

    @Test
    void exportEscapesFormulaInEnrollmentApplicantAndPhone() {
        authenticate(new SecurityUser(1L, "admin", "", "ADMIN", null, true));
        BizEnrollment enrollment = new BizEnrollment();
        enrollment.setApplicantName("+SUM(1,1)");
        enrollment.setPhone("13912345678");
        enrollment.setStatus("PENDING");
        when(enrollmentMapper.selectList(any())).thenReturn(List.of(enrollment));

        ResponseEntity<byte[]> response = controller.exportEnrollments();
        String csv = new String(response.getBody(), StandardCharsets.UTF_8);

        assertThat(csv).contains("'+SUM(1,1)");
        assertThat(csv).contains("139****5678");
        assertThat(csv).doesNotContain("13912345678");
    }

    private void authenticate(SecurityUser user) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }
}
