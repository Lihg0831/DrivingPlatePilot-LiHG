package com.jiakao.ydt.service;

import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.controller.ExamRegistrationController;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizExamVenue;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * SPEC-02B FR-2B-02 / AC-2B-03: ExamRegistrationCommandService unit & ownership tests.
 */
class ExamRegistrationCommandServiceTest {

    private BizExamRegistrationMapper registrationMapper;
    private SysStudentMapper studentMapper;
    private BizExamVenueMapper venueMapper;
    private ExamRegistrationCommandService service;

    @BeforeEach
    void setUp() {
        registrationMapper = mock(BizExamRegistrationMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        venueMapper = mock(BizExamVenueMapper.class);
        service = new ExamRegistrationCommandService(registrationMapper, studentMapper, venueMapper);
    }

    @Test
    void transactionalAnnotationLivesOnServiceNotController() throws NoSuchMethodException {
        Method svcCreate = ExamRegistrationCommandService.class.getMethod("create", SecurityUser.class, ExamRegistrationController.RegBody.class);
        Method svcStatus = ExamRegistrationCommandService.class.getMethod("updateStatus", SecurityUser.class, Long.class, String.class);
        assertThat(svcCreate.isAnnotationPresent(Transactional.class)).isTrue();
        assertThat(svcStatus.isAnnotationPresent(Transactional.class)).isTrue();

        Method ctrlCreate = ExamRegistrationController.class.getMethod("create", ExamRegistrationController.RegBody.class);
        Method ctrlStatus = ExamRegistrationController.class.getMethod("status", Long.class, String.class);
        assertThat(ctrlCreate.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(ctrlStatus.isAnnotationPresent(Transactional.class)).isFalse();
    }

    @Test
    void createResolvesVenueByNameAndDerivesScopeFromStudentProfile() {
        SecurityUser studentUser = new SecurityUser(501L, "stu", "", Roles.STUDENT, 10L, true);
        SysStudent student = new SysStudent();
        student.setId(5L);
        student.setUserId(501L);
        student.setSchoolId(10L);
        when(studentMapper.selectOne(any())).thenReturn(student);

        BizExamVenue venue = new BizExamVenue();
        venue.setId(33L);
        venue.setName("东城考场");
        when(venueMapper.selectOne(any())).thenReturn(venue);

        ExamRegistrationController.RegBody body = new ExamRegistrationController.RegBody();
        body.setVenueName("东城考场");
        body.setExamSubject("SUBJECT2");
        body.setExamDate(LocalDate.now().plusDays(7));

        service.create(studentUser, body);

        ArgumentCaptor<BizExamRegistration> captor = ArgumentCaptor.forClass(BizExamRegistration.class);
        verify(registrationMapper).insert(captor.capture());
        assertThat(captor.getValue().getSchoolId()).isEqualTo(10L);
        assertThat(captor.getValue().getStudentId()).isEqualTo(5L);
        assertThat(captor.getValue().getVenueId()).isEqualTo(33L);
        assertThat(captor.getValue().getStatus()).isEqualTo("SUBMITTED");
    }

    @Test
    void updateStatusEnforcesSchoolOwnershipAndStateMachine() {
        BizExamRegistration reg = new BizExamRegistration();
        reg.setId(12L);
        reg.setSchoolId(10L);
        reg.setStatus("SUBMITTED");
        when(registrationMapper.selectById(12L)).thenReturn(reg);

        // Cross-school and unbound-school SCHOOL accounts must be rejected
        SecurityUser otherSchool = new SecurityUser(2L, "school2", "", Roles.SCHOOL, 99L, true);
        assertThatThrownBy(() -> service.updateStatus(otherSchool, 12L, "APPROVED"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无权限");

        SecurityUser unboundSchool = new SecurityUser(3L, "schoolNull", "", Roles.SCHOOL, null, true);
        assertThatThrownBy(() -> service.updateStatus(unboundSchool, 12L, "APPROVED"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无权限");

        // Illegal transition SUBMITTED -> PASSED
        SecurityUser sameSchool = new SecurityUser(4L, "school1", "", Roles.SCHOOL, 10L, true);
        assertThatThrownBy(() -> service.updateStatus(sameSchool, 12L, "PASSED"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("非法状态流转");

        // Legal transitions SUBMITTED -> APPROVED -> PASSED
        service.updateStatus(sameSchool, 12L, "APPROVED");
        assertThat(reg.getStatus()).isEqualTo("APPROVED");
        service.updateStatus(sameSchool, 12L, "PASSED");
        assertThat(reg.getStatus()).isEqualTo("PASSED");
        verify(registrationMapper, times(2)).updateById(reg);
    }
}
