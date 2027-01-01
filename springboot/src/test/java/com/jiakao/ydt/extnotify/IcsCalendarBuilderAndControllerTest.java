package com.jiakao.ydt.extnotify;

import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.IntegrationProperties;
import com.jiakao.ydt.controller.AppointmentController;
import com.jiakao.ydt.controller.ExamRegistrationController;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.extnotify.ics.IcsCalendarBuilder;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.AppointmentCommandService;
import com.jiakao.ydt.service.ExamReadinessService;
import com.jiakao.ydt.service.ExamRegistrationCommandService;
import com.jiakao.ydt.service.UserDisplayService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class IcsCalendarBuilderAndControllerTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-30T08:00:00Z"), ZoneOffset.UTC);

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void buildsAppointmentAndExamIcsWithEscapingCrlfProtectionAnd75OctetFolding() {
        IcsCalendarBuilder builder = new IcsCalendarBuilder(FIXED_CLOCK);

        BizAppointment appt = new BizAppointment();
        appt.setId(42L);
        appt.setSubjectType("SUBJECT2");
        appt.setAppointmentTime(LocalDateTime.of(2026, 12, 31, 14, 30));
        appt.setDurationMinutes(90);
        appt.setCoachNickname("张教练\r\nATTENDEE:mailto:evil@attacker.com\rX-INJECT:1");
        appt.setStudentNickname("李学员");
        appt.setRemark("倒车入库;侧方停车,练习\\要点\n多行备注" + "超长中文描述测试UTF8七十五字节安全折行".repeat(6));

        byte[] bytes = builder.buildAppointmentIcs(appt, "阳光驾校", "光谷大道100号");
        String ics = new String(bytes, StandardCharsets.UTF_8);

        assertThat(ics).contains("\r\n");
        assertThat(ics).contains("BEGIN:VCALENDAR\r\n");
        assertThat(ics).contains("BEGIN:VEVENT\r\n");
        assertThat(ics).contains("UID:ydt-appt-42@jiakao-ydt\r\n");
        assertThat(ics).contains("DTSTART;TZID=Asia/Shanghai:20261231T143000\r\n");
        assertThat(ics).contains("DTEND;TZID=Asia/Shanghai:20261231T160000\r\n");
        assertThat(ics).contains("TRIGGER:-PT2H\r\n");
        assertThat(ics).contains("END:VALARM\r\n");

        // CRLF injection prevented: no bare property lines starting with ATTENDEE: or X-INJECT:
        String unfolded = ics.replace("\r\n ", "");
        List<String> lines = List.of(unfolded.split("\r\n"));
        assertThat(lines).noneMatch(l -> l.startsWith("ATTENDEE:") || l.startsWith("X-INJECT:"));
        assertThat(unfolded).contains("倒车入库\\;侧方停车\\,练习\\\\要点\\n多行备注");

        // Every physical line <= 75 octets
        for (String physicalLine : ics.split("\r\n")) {
            assertThat(physicalLine.getBytes(StandardCharsets.UTF_8).length)
                    .as("Line exceeds 75 octets: %s", physicalLine)
                    .isLessThanOrEqualTo(75);
        }

        // Exam ICS check
        BizExamRegistration reg = new BizExamRegistration();
        reg.setId(88L);
        reg.setExamSubject("SUBJECT3");
        reg.setExamDate(LocalDate.of(2027, 1, 5));
        reg.setVenueName("武汉沌口考场;二号厅");
        reg.setStudentNickname("李学员");
        reg.setOfficialReceiptNo("HB12123-9988");

        String examIcs = new String(builder.buildExamRegistrationIcs(reg), StandardCharsets.UTF_8);
        assertThat(examIcs).contains("UID:ydt-exam-88@jiakao-ydt\r\n");
        assertThat(examIcs).contains("DTSTART;TZID=Asia/Shanghai:20270105T090000\r\n");
        assertThat(examIcs).contains("DTEND;TZID=Asia/Shanghai:20270105T103000\r\n");
        assertThat(examIcs).contains("TRIGGER:-PT24H\r\n");
        assertThat(examIcs.replace("\r\n ", "")).contains("LOCATION:武汉沌口考场\\;二号厅");
    }

    @Test
    void appointmentIcsEnforcesOwnershipStatusAndHeaders() {
        BizAppointmentMapper appointmentMapper = mock(BizAppointmentMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        UserDisplayService userDisplayService = mock(UserDisplayService.class);
        AppointmentCommandService cmdService = new AppointmentCommandService(
                appointmentMapper, studentMapper, coachMapper, mock(BizTrainingMapper.class), new IntegrationProperties());
        AppointmentController controller = new AppointmentController(
                appointmentMapper, studentMapper, coachMapper, userDisplayService, cmdService,
                null, schoolMapper, new IcsCalendarBuilder(FIXED_CLOCK));

        BizAppointment appt = new BizAppointment();
        appt.setId(12L);
        appt.setSchoolId(10L);
        appt.setStudentId(1L);
        appt.setCoachId(20L);
        appt.setSubjectType("SUBJECT2");
        appt.setAppointmentTime(LocalDateTime.of(2027, 1, 2, 10, 0));
        appt.setDurationMinutes(120);
        appt.setStatus("BOOKED");
        when(appointmentMapper.selectById(12L)).thenReturn(appt);

        SysSchool school = new SysSchool();
        school.setId(10L);
        school.setName("阳光驾校");
        when(schoolMapper.selectById(10L)).thenReturn(school);

        // Student self allowed
        setAuth(501L, Roles.STUDENT, 10L);
        SysStudent ownStudent = new SysStudent();
        ownStudent.setId(1L);
        ownStudent.setUserId(501L);
        when(studentMapper.selectOne(any())).thenReturn(ownStudent);

        ResponseEntity<byte[]> resp = controller.exportIcs(12L);
        assertThat(resp.getHeaders().getContentType().toString()).contains("text/calendar");
        assertThat(resp.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                .isEqualTo("attachment; filename=\"appointment-12.ics\"");
        assertThat(resp.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(new String(resp.getBody(), StandardCharsets.UTF_8)).contains("UID:ydt-appt-12@jiakao-ydt");

        // Another student -> 403
        setAuth(502L, Roles.STUDENT, 10L);
        SysStudent otherStudent = new SysStudent();
        otherStudent.setId(2L);
        otherStudent.setUserId(502L);
        when(studentMapper.selectOne(any())).thenReturn(otherStudent);
        assertThatThrownBy(() -> controller.exportIcs(12L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // Assigned coach allowed; other coach -> 403
        setAuth(601L, Roles.COACH, 10L);
        SysCoach ownCoach = new SysCoach();
        ownCoach.setId(20L);
        when(coachMapper.selectOne(any())).thenReturn(ownCoach);
        assertThat(controller.exportIcs(12L).getStatusCode().value()).isEqualTo(200);

        SysCoach otherCoach = new SysCoach();
        otherCoach.setId(21L);
        when(coachMapper.selectOne(any())).thenReturn(otherCoach);
        assertThatThrownBy(() -> controller.exportIcs(12L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // Owning school allowed; other school -> 403
        setAuth(701L, Roles.SCHOOL, 10L);
        assertThat(controller.exportIcs(12L).getStatusCode().value()).isEqualTo(200);
        setAuth(702L, Roles.SCHOOL, 99L);
        assertThatThrownBy(() -> controller.exportIcs(12L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // ADMIN allowed, CANCELLED rejected with 400
        setAuth(1L, Roles.ADMIN, null);
        appt.setStatus("CANCELLED");
        assertThatThrownBy(() -> controller.exportIcs(12L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
    }

    @Test
    void examRegistrationIcsEnforcesCoachSchoolIdorAndApprovedStatus() {
        BizExamRegistrationMapper regMapper = mock(BizExamRegistrationMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        UserDisplayService userDisplayService = mock(UserDisplayService.class);
        ExamRegistrationController controller = new ExamRegistrationController(
                regMapper, studentMapper, coachMapper, userDisplayService,
                mock(ExamRegistrationCommandService.class), mock(ExamReadinessService.class),
                new IcsCalendarBuilder(FIXED_CLOCK));

        BizExamRegistration reg = new BizExamRegistration();
        reg.setId(88L);
        reg.setSchoolId(10L);
        reg.setStudentId(5L);
        reg.setExamSubject("SUBJECT2");
        reg.setExamDate(LocalDate.of(2027, 1, 10));
        reg.setStatus("APPROVED");
        when(regMapper.selectById(88L)).thenReturn(reg);

        SysStudent student = new SysStudent();
        student.setId(5L);
        student.setUserId(501L);
        student.setSchoolId(10L);
        student.setCoachId(20L);
        when(studentMapper.selectById(5L)).thenReturn(student);

        // Bound coach (coachId=20, schoolId=10) allowed
        setAuth(601L, Roles.COACH, 10L);
        SysCoach boundCoach = new SysCoach();
        boundCoach.setId(20L);
        boundCoach.setSchoolId(10L);
        when(coachMapper.selectOne(any())).thenReturn(boundCoach);
        ResponseEntity<byte[]> resp = controller.exportIcs(88L);
        assertThat(resp.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                .isEqualTo("attachment; filename=\"exam-88.ics\"");
        assertThat(resp.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(new String(resp.getBody(), StandardCharsets.UTF_8))
                .contains("DTSTART;TZID=Asia/Shanghai:20270110T090000")
                .contains("TRIGGER:-PT24H");

        // Same school unbound coach -> 403
        SysCoach sameSchoolOtherCoach = new SysCoach();
        sameSchoolOtherCoach.setId(21L);
        sameSchoolOtherCoach.setSchoolId(10L);
        when(coachMapper.selectOne(any())).thenReturn(sameSchoolOtherCoach);
        assertThatThrownBy(() -> controller.exportIcs(88L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // Different school coach even with same coachId -> 403
        SysCoach crossSchoolCoach = new SysCoach();
        crossSchoolCoach.setId(20L);
        crossSchoolCoach.setSchoolId(99L);
        when(coachMapper.selectOne(any())).thenReturn(crossSchoolCoach);
        assertThatThrownBy(() -> controller.exportIcs(88L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // Student self allowed
        setAuth(501L, Roles.STUDENT, 10L);
        when(studentMapper.selectOne(any())).thenReturn(student);
        assertThat(controller.exportIcs(88L).getStatusCode().value()).isEqualTo(200);

        // SUBMITTED or null examDate -> 400
        setAuth(1L, Roles.ADMIN, null);
        reg.setStatus("SUBMITTED");
        assertThatThrownBy(() -> controller.exportIcs(88L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        reg.setStatus("APPROVED");
        reg.setExamDate(null);
        assertThatThrownBy(() -> controller.exportIcs(88L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
    }

    private static void setAuth(Long userId, String role, Long schoolId) {
        SecurityUser user = new SecurityUser(userId, role.toLowerCase(), "", role, schoolId, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }
}
