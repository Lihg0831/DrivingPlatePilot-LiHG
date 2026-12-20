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

    @Test
    void passingExamAutomaticallyAdvancesStudentLearningStageMonotonically() {
        SecurityUser schoolUser = new SecurityUser(4L, "school1", "", Roles.SCHOOL, 10L, true);

        // SUBJECT1 -> stage 2, SUBJECT2 -> stage 3, SUBJECT3 -> stage 4, SUBJECT4 -> stage 5
        String[][] cases = {
                {"SUBJECT1", "1", "2"},
                {"SUBJECT2", "2", "3"},
                {"SUBJECT3", "3", "4"},
                {"SUBJECT4", "4", "5"},
        };
        for (String[] c : cases) {
            BizExamRegistration reg = new BizExamRegistration();
            reg.setId(100L);
            reg.setSchoolId(10L);
            reg.setStudentId(21L);
            reg.setExamSubject(c[0]);
            reg.setStatus("APPROVED");
            when(registrationMapper.selectById(100L)).thenReturn(reg);

            SysStudent student = new SysStudent();
            student.setId(21L);
            student.setSchoolId(10L);
            student.setLearningStage(Integer.parseInt(c[1]));
            when(studentMapper.selectById(21L)).thenReturn(student);

            service.updateStatus(schoolUser, 100L, "PASSED");

            assertThat(student.getLearningStage())
                    .as("考试通过 %s 后应自动推进至阶段 %s", c[0], c[2])
                    .isEqualTo(Integer.parseInt(c[2]));
            verify(studentMapper).updateById(student);
            clearInvocations(studentMapper);
        }

        // Monotonic guard: already at stage 4 passing SUBJECT1 must NOT downgrade
        BizExamRegistration oldSubjectReg = new BizExamRegistration();
        oldSubjectReg.setId(101L);
        oldSubjectReg.setSchoolId(10L);
        oldSubjectReg.setStudentId(22L);
        oldSubjectReg.setExamSubject("SUBJECT1");
        oldSubjectReg.setStatus("APPROVED");
        when(registrationMapper.selectById(101L)).thenReturn(oldSubjectReg);

        SysStudent advancedStudent = new SysStudent();
        advancedStudent.setId(22L);
        advancedStudent.setSchoolId(10L);
        advancedStudent.setLearningStage(4);
        when(studentMapper.selectById(22L)).thenReturn(advancedStudent);

        service.updateStatus(schoolUser, 101L, "PASSED");

        assertThat(advancedStudent.getLearningStage()).isEqualTo(4);
        verify(studentMapper, never()).updateById(advancedStudent);
    }

    @Test
    void failedStatusEnforcesSubjectPassLinesDoesNotAdvanceStageAndPublishesEvent() {
        org.springframework.context.ApplicationEventPublisher publisher =
                mock(org.springframework.context.ApplicationEventPublisher.class);
        ExamRegistrationCommandService serviceWithEvents = new ExamRegistrationCommandService(
                registrationMapper, studentMapper, venueMapper, publisher);
        SecurityUser schoolUser = new SecurityUser(4L, "school1", "", Roles.SCHOOL, 10L, true);

        // SUBJECT2 pass line is 80: PASSED with 79 -> 400, FAILED with 80 -> 400, FAILED with 75 -> OK
        BizExamRegistration sub2 = new BizExamRegistration();
        sub2.setId(201L);
        sub2.setSchoolId(10L);
        sub2.setStudentId(21L);
        sub2.setExamSubject("SUBJECT2");
        sub2.setStatus("APPROVED");
        when(registrationMapper.selectById(201L)).thenReturn(sub2);

        assertThatThrownBy(() -> serviceWithEvents.updateStatus(schoolUser, 201L, "PASSED", 79))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("80");
        assertThatThrownBy(() -> serviceWithEvents.updateStatus(schoolUser, 201L, "FAILED", 80))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("80");

        serviceWithEvents.updateStatus(schoolUser, 201L, "FAILED", 75);
        assertThat(sub2.getStatus()).isEqualTo("FAILED");
        assertThat(sub2.getExamScore()).isEqualTo(75);
        verify(studentMapper, never()).updateById(any());
        verify(publisher).publishEvent(any(com.jiakao.ydt.alert.event.ExamResultRecordedEvent.class));

        // SUBJECT1 pass line is 90: PASSED with 85 -> 400, PASSED with 92 -> OK
        BizExamRegistration sub1 = new BizExamRegistration();
        sub1.setId(202L);
        sub1.setSchoolId(10L);
        sub1.setStudentId(22L);
        sub1.setExamSubject("SUBJECT1");
        sub1.setStatus("APPROVED");
        when(registrationMapper.selectById(202L)).thenReturn(sub1);
        SysStudent st = new SysStudent();
        st.setId(22L);
        st.setLearningStage(1);
        when(studentMapper.selectById(22L)).thenReturn(st);

        assertThatThrownBy(() -> serviceWithEvents.updateStatus(schoolUser, 202L, "PASSED", 85))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("90");

        serviceWithEvents.updateStatus(schoolUser, 202L, "PASSED", 92);
        assertThat(sub1.getStatus()).isEqualTo("PASSED");
        assertThat(sub1.getExamScore()).isEqualTo(92);
        assertThat(st.getLearningStage()).isEqualTo(2);
    }
}
