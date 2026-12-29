package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.dto.AiReviewTrendVO;
import com.jiakao.ydt.entity.*;
import com.jiakao.ydt.mapper.*;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.service.ReviewTrendService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 数据报表与导出
 */
@RestController
@RequestMapping("/reports")
public class ReportController {

    private static final int MAX_EXPORT_ROWS = 100_000;

    private final BizEnrollmentMapper enrollmentMapper;
    private final BizAppointmentMapper appointmentMapper;
    private final BizMockExamMapper mockExamMapper;
    private final BizExamRegistrationMapper examRegistrationMapper;
    private final BizTrainingMapper trainingMapper;
    private final BizQuestionMapper questionMapper;
    private final SysUserMapper userMapper;
    private final SysStudentMapper studentMapper;
    private final ReviewTrendService reviewTrendService;

    public ReportController(
            BizEnrollmentMapper enrollmentMapper,
            BizAppointmentMapper appointmentMapper,
            BizMockExamMapper mockExamMapper,
            BizExamRegistrationMapper examRegistrationMapper,
            BizTrainingMapper trainingMapper,
            BizQuestionMapper questionMapper,
            SysUserMapper userMapper,
            SysStudentMapper studentMapper) {
        this(enrollmentMapper, appointmentMapper, mockExamMapper, examRegistrationMapper,
                trainingMapper, questionMapper, userMapper, studentMapper, null);
    }

    @Autowired
    public ReportController(
            BizEnrollmentMapper enrollmentMapper,
            BizAppointmentMapper appointmentMapper,
            BizMockExamMapper mockExamMapper,
            BizExamRegistrationMapper examRegistrationMapper,
            BizTrainingMapper trainingMapper,
            BizQuestionMapper questionMapper,
            SysUserMapper userMapper,
            SysStudentMapper studentMapper,
            ReviewTrendService reviewTrendService) {
        this.enrollmentMapper = enrollmentMapper;
        this.appointmentMapper = appointmentMapper;
        this.mockExamMapper = mockExamMapper;
        this.examRegistrationMapper = examRegistrationMapper;
        this.trainingMapper = trainingMapper;
        this.questionMapper = questionMapper;
        this.userMapper = userMapper;
        this.studentMapper = studentMapper;
        this.reviewTrendService = reviewTrendService;
    }

    @GetMapping("/dashboard")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<Map<String, Object>> dashboard() {
        SecurityUser u = SecurityUtils.requireUser();
        Long schoolId = scopedSchoolId(u);

        Map<String, Object> m = new HashMap<>();
        m.put("enrollmentByStatus", countEnrollmentByStatus(schoolId));
        m.put("appointmentByStatus", countAppointmentByStatus(schoolId));
        m.put("examRegByStatus", countExamRegByStatus(schoolId));
        m.put("studentTotal", countStudents(schoolId));
        m.put("mockAvgScore", avgMockScore(schoolId));
        AiReviewTrendVO reviewTrend = reviewTrendService != null
                ? reviewTrendService.buildDashboardTrend(schoolId, LocalDateTime.now())
                : AiReviewTrendVO.empty(schoolId == null ? "全平台学员评价" : "本校学员评价", 90);
        m.put("reviewTrend", reviewTrend);
        return R.ok(m);
    }

    private Map<String, Long> countEnrollmentByStatus(Long schoolId) {
        LambdaQueryWrapper<BizEnrollment> q = new LambdaQueryWrapper<>();
        if (schoolId != null) {
            q.eq(BizEnrollment::getSchoolId, schoolId);
        }
        List<BizEnrollment> list = enrollmentMapper.selectList(q);
        return list.stream().collect(Collectors.groupingBy(
                item -> statusOrUnknown(item.getStatus()), Collectors.counting()));
    }

    private Map<String, Long> countAppointmentByStatus(Long schoolId) {
        LambdaQueryWrapper<BizAppointment> q = new LambdaQueryWrapper<>();
        if (schoolId != null) {
            q.eq(BizAppointment::getSchoolId, schoolId);
        }
        List<BizAppointment> list = appointmentMapper.selectList(q);
        return list.stream().collect(Collectors.groupingBy(
                item -> statusOrUnknown(item.getStatus()), Collectors.counting()));
    }

    private Map<String, Long> countExamRegByStatus(Long schoolId) {
        LambdaQueryWrapper<BizExamRegistration> q = new LambdaQueryWrapper<>();
        if (schoolId != null) {
            q.eq(BizExamRegistration::getSchoolId, schoolId);
        }
        List<BizExamRegistration> list = examRegistrationMapper.selectList(q);
        return list.stream().collect(Collectors.groupingBy(
                item -> statusOrUnknown(item.getStatus()), Collectors.counting()));
    }

    private long countStudents(Long schoolId) {
        LambdaQueryWrapper<SysStudent> q = new LambdaQueryWrapper<>();
        if (schoolId != null) {
            q.eq(SysStudent::getSchoolId, schoolId);
        }
        return studentMapper.selectCount(q);
    }

    private double avgMockScore(Long schoolId) {
        double raw;
        if (schoolId == null) {
            List<BizMockExam> list = mockExamMapper.selectList(new LambdaQueryWrapper<>());
            raw = list.stream().filter(e -> e != null && e.getScore() != null)
                    .mapToInt(BizMockExam::getScore).average().orElse(0);
        } else {
            List<SysStudent> sts = studentMapper.selectList(new LambdaQueryWrapper<SysStudent>().eq(SysStudent::getSchoolId, schoolId));
            if (sts.isEmpty()) {
                return 0;
            }
            List<Long> uids = sts.stream().map(SysStudent::getUserId).collect(Collectors.toList());
            List<BizMockExam> exams = mockExamMapper.selectList(new LambdaQueryWrapper<BizMockExam>().in(BizMockExam::getUserId, uids));
            raw = exams.stream().filter(e -> e != null && e.getScore() != null)
                    .mapToInt(BizMockExam::getScore).average().orElse(0);
        }
        return BigDecimal.valueOf(raw).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    @GetMapping("/export/enrollments")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    @AuditLog(module = "REPORT", action = "REPORT_EXPORT", resourceType = "REPORT", resourceIdSpel = "'enrollments'", summary = "导出招生报名报表")
    public ResponseEntity<byte[]> exportEnrollments() {
        SecurityUser u = SecurityUtils.requireUser();
        LambdaQueryWrapper<BizEnrollment> q = new LambdaQueryWrapper<>();
        Long schoolId = scopedSchoolId(u);
        if (schoolId != null) {
            q.eq(BizEnrollment::getSchoolId, schoolId);
        }
        q.last("LIMIT " + (MAX_EXPORT_ROWS + 1));
        List<BizEnrollment> list = enrollmentMapper.selectList(q);
        assertExportSize(list);
        StringBuilder sb = new StringBuilder();
        sb.append("id,schoolId,applicantName,phone,status,source,createTime\n");
        for (BizEnrollment e : list) {
            sb.append(e.getId()).append(',')
                    .append(e.getSchoolId()).append(',')
                    .append(csv(e.getApplicantName())).append(',')
                    .append(csv(maskPhone(e.getPhone()))).append(',')
                    .append(e.getStatus()).append(',')
                    .append(csv(e.getSource())).append(',')
                    .append(e.getCreateTime()).append('\n');
        }
        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=enrollments.csv")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(bytes);
    }
    @GetMapping("/export/appointments")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    @AuditLog(module = "REPORT", action = "REPORT_EXPORT", resourceType = "REPORT", resourceIdSpel = "'appointments'", summary = "导出练车预约报表")
    public ResponseEntity<byte[]> exportAppointments() {
        SecurityUser u = SecurityUtils.requireUser();
        LambdaQueryWrapper<BizAppointment> q = new LambdaQueryWrapper<>();
        Long schoolId = scopedSchoolId(u);
        if (schoolId != null) {
            q.eq(BizAppointment::getSchoolId, schoolId);
        }
        q.last("LIMIT " + (MAX_EXPORT_ROWS + 1));
        List<BizAppointment> list = appointmentMapper.selectList(q);
        assertExportSize(list);
        StringBuilder sb = new StringBuilder();
        sb.append("id,schoolId,studentId,coachId,subjectType,appointmentTime,status,remark,createTime\n");
        for (BizAppointment a : list) {
            sb.append(a.getId()).append(',')
                    .append(a.getSchoolId()).append(',')
                    .append(a.getStudentId()).append(',')
                    .append(a.getCoachId()).append(',')
                    .append(a.getSubjectType()).append(',')
                    .append(a.getAppointmentTime()).append(',')
                    .append(a.getStatus()).append(',')
                    .append(csv(a.getRemark())).append(',')
                    .append(a.getCreateTime()).append('\n');
        }
        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=appointments.csv")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(bytes);
    }

    @GetMapping("/export/trainings")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    @AuditLog(module = "REPORT", action = "REPORT_EXPORT", resourceType = "REPORT", resourceIdSpel = "'trainings'", summary = "导出练车培训报表")
    public ResponseEntity<byte[]> exportTrainings() {
        SecurityUser u = SecurityUtils.requireUser();
        LambdaQueryWrapper<BizTraining> q = new LambdaQueryWrapper<>();
        Long schoolId = scopedSchoolId(u);
        if (schoolId != null) {
            q.eq(BizTraining::getSchoolId, schoolId);
        }
        q.last("LIMIT " + (MAX_EXPORT_ROWS + 1));
        List<BizTraining> list = trainingMapper.selectList(q);
        assertExportSize(list);
        StringBuilder sb = new StringBuilder();
        sb.append("id,appointmentId,schoolId,studentId,coachId,subjectType,trainingDate,checkInTime,durationHours,score,content,createTime\n");
        for (BizTraining t : list) {
            sb.append(t.getId()).append(',')
                    .append(t.getAppointmentId()).append(',')
                    .append(t.getSchoolId()).append(',')
                    .append(t.getStudentId()).append(',')
                    .append(t.getCoachId()).append(',')
                    .append(t.getSubjectType()).append(',')
                    .append(t.getTrainingDate()).append(',')
                    .append(t.getCheckInTime()).append(',')
                    .append(t.getDurationHours()).append(',')
                    .append(t.getScore()).append(',')
                    .append(csv(t.getContent())).append(',')
                    .append(t.getCreateTime()).append('\n');
        }
        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=trainings.csv")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(bytes);
    }

    @GetMapping("/export/exam-registrations")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    @AuditLog(module = "REPORT", action = "REPORT_EXPORT", resourceType = "REPORT", resourceIdSpel = "'exam-registrations'", summary = "导出考场报考报表")
    public ResponseEntity<byte[]> exportExamRegistrations() {
        SecurityUser u = SecurityUtils.requireUser();
        LambdaQueryWrapper<BizExamRegistration> q = new LambdaQueryWrapper<>();
        Long schoolId = scopedSchoolId(u);
        if (schoolId != null) {
            q.eq(BizExamRegistration::getSchoolId, schoolId);
        }
        q.last("LIMIT " + (MAX_EXPORT_ROWS + 1));
        List<BizExamRegistration> list = examRegistrationMapper.selectList(q);
        assertExportSize(list);
        StringBuilder sb = new StringBuilder();
        sb.append("id,schoolId,studentId,venueId,examSubject,examDate,status,remark,createTime\n");
        for (BizExamRegistration r : list) {
            sb.append(r.getId()).append(',')
                    .append(r.getSchoolId()).append(',')
                    .append(r.getStudentId()).append(',')
                    .append(r.getVenueId()).append(',')
                    .append(r.getExamSubject()).append(',')
                    .append(r.getExamDate()).append(',')
                    .append(r.getStatus()).append(',')
                    .append(csv(r.getRemark())).append(',')
                    .append(r.getCreateTime()).append('\n');
        }
        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=exam_registrations.csv")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(bytes);
    }

    @GetMapping("/export/questions")
    @PreAuthorize("hasAnyRole('ADMIN')")
    @AuditLog(module = "REPORT", action = "REPORT_EXPORT", resourceType = "REPORT", resourceIdSpel = "'questions'", summary = "导出全量题库报表")
    public ResponseEntity<byte[]> exportQuestions() {
        // only global ADMIN can export question bank
        LambdaQueryWrapper<BizQuestion> query = new LambdaQueryWrapper<>();
        query.last("LIMIT " + (MAX_EXPORT_ROWS + 1));
        List<BizQuestion> list = questionMapper.selectList(query);
        assertExportSize(list);
        StringBuilder sb = new StringBuilder();
        sb.append("id,subject,qType,title,optionA,optionB,optionC,optionD,answer,analysis,imageUrl,chapter,createTime\n");
        for (BizQuestion q : list) {
            sb.append(q.getId()).append(',')
                    .append(q.getSubject()).append(',')
                    .append(q.getQType()).append(',')
                    .append(csv(q.getTitle())).append(',')
                    .append(csv(q.getOptionA())).append(',')
                    .append(csv(q.getOptionB())).append(',')
                    .append(csv(q.getOptionC())).append(',')
                    .append(csv(q.getOptionD())).append(',')
                    .append(q.getAnswer()).append(',')
                    .append(csv(q.getAnalysis())).append(',')
                    .append(csv(q.getImageUrl())).append(',')
                    .append(csv(q.getChapter())).append(',')
                    .append(q.getCreateTime()).append('\n');
        }
        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=questions.csv")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(bytes);
    }

    @GetMapping("/export/users")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    @AuditLog(module = "REPORT", action = "REPORT_EXPORT", resourceType = "REPORT", resourceIdSpel = "'users'", summary = "导出用户列表报表")
    public ResponseEntity<byte[]> exportUsers() {
        SecurityUser u = SecurityUtils.requireUser();
        LambdaQueryWrapper<com.jiakao.ydt.entity.SysUser> q = new LambdaQueryWrapper<>();
        Long schoolId = scopedSchoolId(u);
        if (schoolId != null) {
            q.eq(com.jiakao.ydt.entity.SysUser::getSchoolId, schoolId);
        }
        q.last("LIMIT " + (MAX_EXPORT_ROWS + 1));
        List<com.jiakao.ydt.entity.SysUser> list = userMapper.selectList(q);
        assertExportSize(list);
        StringBuilder sb = new StringBuilder();
        sb.append("id,username,nickname,phone,email,roleCode,schoolId,status,createTime\n");
        for (com.jiakao.ydt.entity.SysUser s : list) {
            sb.append(s.getId()).append(',')
                    .append(csv(s.getUsername())).append(',')
                    .append(csv(s.getNickname())).append(',')
                    .append(csv(maskPhone(s.getPhone()))).append(',')
                    .append(csv(maskEmail(s.getEmail()))).append(',')
                    .append(s.getRoleCode()).append(',')
                    .append(s.getSchoolId()).append(',')
                    .append(s.getStatus()).append(',')
                    .append(s.getCreateTime()).append('\n');
        }
        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=users.csv")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(bytes);
    }

    private String csv(String s) {
        if (s == null) {
            return "";
        }
        String x = s.replace("\r", " ").replace("\n", " ");
        // Prefix spreadsheet formula cells so opening the CSV cannot execute
        // user-controlled formulas such as =HYPERLINK(...) or +SUM(...).
        if (startsWithFormula(x)) {
            x = "'" + x;
        }
        x = x.replace("\"", "\"\"");
        if (x.contains(",") || x.contains("\"") || x.contains("\n")) {
            return "\"" + x + "\"";
        }
        return x;
    }

    private Long scopedSchoolId(SecurityUser user) {
        if (Roles.SCHOOL.equalsIgnoreCase(user.getRoleCode())) {
            if (user.getSchoolId() == null) {
                throw new com.jiakao.ydt.common.exception.BusinessException("驾校身份未绑定组织范围");
            }
            return user.getSchoolId();
        }
        return null;
    }

    private String statusOrUnknown(String status) {
        return status == null || status.isBlank() ? "UNKNOWN" : status;
    }

    private void assertExportSize(List<?> rows) {
        if (rows != null && rows.size() > MAX_EXPORT_ROWS) {
            throw new com.jiakao.ydt.common.exception.BusinessException(
                    "导出数据量超过" + MAX_EXPORT_ROWS + "条，请缩小范围后重试");
        }
    }

    private boolean startsWithFormula(String value) {
        String trimmed = value == null ? "" : value.stripLeading();
        return !trimmed.isEmpty() && switch (trimmed.charAt(0)) {
            case '=', '+', '-', '@' -> true;
            default -> false;
        };
    }

    private String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) {
            return "";
        }
        String value = phone.trim();
        if (value.length() <= 7) {
            return "***";
        }
        return value.substring(0, Math.min(3, value.length() - 4))
                + "****" + value.substring(value.length() - 4);
    }

    private String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return "";
        }
        String value = email.trim();
        int at = value.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        String local = value.substring(0, at);
        if (local.length() <= 2) {
            return local.charAt(0) + "****" + value.substring(at);
        }
        return local.charAt(0) + "****" + local.charAt(local.length() - 1) + value.substring(at);
    }
}
