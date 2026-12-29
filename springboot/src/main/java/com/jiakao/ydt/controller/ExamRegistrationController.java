package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.dto.ExamReadinessDto;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.service.ExamReadinessService;
import com.jiakao.ydt.service.ExamRegistrationCommandService;
import com.jiakao.ydt.service.UserDisplayService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * 考场报考
 */
@RestController
@RequestMapping("/exam-registrations")
public class ExamRegistrationController {

    private final BizExamRegistrationMapper registrationMapper;
    private final SysStudentMapper studentMapper;
    private final SysCoachMapper coachMapper;
    private final UserDisplayService userDisplayService;
    private final ExamRegistrationCommandService examRegistrationCommandService;
    private final ExamReadinessService examReadinessService;

    @Autowired
    public ExamRegistrationController(
            BizExamRegistrationMapper registrationMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            UserDisplayService userDisplayService,
            ExamRegistrationCommandService examRegistrationCommandService,
            ExamReadinessService examReadinessService) {
        this.registrationMapper = registrationMapper;
        this.studentMapper = studentMapper;
        this.coachMapper = coachMapper;
        this.userDisplayService = userDisplayService;
        this.examRegistrationCommandService = examRegistrationCommandService;
        this.examReadinessService = examReadinessService;
    }

    /** Backwards-compatible constructor for existing unit tests. */
    public ExamRegistrationController(
            BizExamRegistrationMapper registrationMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            UserDisplayService userDisplayService,
            ExamRegistrationCommandService examRegistrationCommandService) {
        this(registrationMapper, studentMapper, coachMapper, userDisplayService, examRegistrationCommandService, null);
    }

    public R<Page<BizExamRegistration>> page(long current, long size) {
        return page(current, size, null, null, null);
    }

    public R<Page<BizExamRegistration>> page(long current, long size, String status, String keyword) {
        return page(current, size, status, keyword, null);
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public R<Page<BizExamRegistration>> page(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "100") long size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String examSubject) {
        SecurityUser u = SecurityUtils.requireUser();
        LambdaQueryWrapper<BizExamRegistration> q = new LambdaQueryWrapper<>();
        List<Long> scopedStudentIds = null;
        Long scopedSchoolId = null;
        if (Roles.STUDENT.equals(u.getRoleCode())) {
            SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>().eq(SysStudent::getUserId, u.getId()));
            if (st == null) {
                return R.ok(new Page<>(current, size));
            }
            q.eq(BizExamRegistration::getStudentId, st.getId());
        } else if (Roles.COACH.equals(u.getRoleCode())) {
            SysCoach coach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>().eq(SysCoach::getUserId, u.getId()));
            if (coach == null) {
                return R.ok(new Page<>(current, size));
            }
            List<SysStudent> studs = studentMapper.selectList(new LambdaQueryWrapper<SysStudent>()
                    .eq(SysStudent::getCoachId, coach.getId()));
            if (studs.isEmpty()) {
                return R.ok(new Page<>(current, size));
            }
            scopedStudentIds = studs.stream().map(SysStudent::getId).collect(Collectors.toList());
            q.in(BizExamRegistration::getStudentId, scopedStudentIds);
        } else if (Roles.SCHOOL.equals(u.getRoleCode()) && u.getSchoolId() != null) {
            scopedSchoolId = u.getSchoolId();
            q.eq(BizExamRegistration::getSchoolId, scopedSchoolId);
        }
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status.trim())) {
            q.eq(BizExamRegistration::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        if (examSubject != null && !examSubject.isBlank() && !"ALL".equalsIgnoreCase(examSubject.trim())) {
            q.eq(BizExamRegistration::getExamSubject, examSubject.trim().toUpperCase(Locale.ROOT));
        }
        if (keyword != null && !keyword.isBlank() && !Roles.STUDENT.equals(u.getRoleCode())) {
            List<Long> matched = userDisplayService.findStudentIdsByKeyword(
                    keyword.trim(), scopedStudentIds, scopedSchoolId);
            if (matched.isEmpty()) {
                return R.ok(new Page<>(current, size));
            }
            q.in(BizExamRegistration::getStudentId, matched);
        }
        q.orderByDesc(BizExamRegistration::getUpdateTime).orderByDesc(BizExamRegistration::getId);
        Page<BizExamRegistration> page = registrationMapper.selectPage(new Page<>(current, size), q);
        userDisplayService.fillExamRegistrationStudents(page.getRecords());
        return R.ok(page);
    }

    @GetMapping("/readiness")
    @PreAuthorize("hasRole('STUDENT')")
    public R<ExamReadinessDto> readiness(@RequestParam(defaultValue = "SUBJECT1") String examSubject) {
        return R.ok(examReadinessService.evaluate(SecurityUtils.requireUser(), examSubject));
    }

    @PostMapping
    @PreAuthorize("hasRole('STUDENT')")
    public R<Void> create(@Valid @RequestBody RegBody body) {
        examRegistrationCommandService.create(SecurityUtils.requireUser(), body);
        return R.ok();
    }

    @PutMapping("/{id}/official-booking")
    @PreAuthorize("hasRole('STUDENT')")
    public R<BizExamRegistration> syncOfficialBooking(
            @PathVariable Long id,
            @Valid @RequestBody OfficialBookingBody body) {
        return R.ok(examRegistrationCommandService.syncOfficialBooking(
                SecurityUtils.requireUser(), id, body.getOfficialBookingStatus(), body.getOfficialReceiptNo()));
    }

    public R<Void> status(Long id, String status) {
        return status(id, status, null);
    }

    @PutMapping("/{id}/status")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<Void> status(
            @PathVariable Long id,
            @RequestParam String status,
            @RequestParam(required = false) Integer examScore) {
        examRegistrationCommandService.updateStatus(SecurityUtils.requireUser(), id, status, examScore);
        return R.ok();
    }

    @PutMapping("/students/{studentId}/learning-permit")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<SysStudent> updateLearningPermit(
            @PathVariable Long studentId,
            @Valid @RequestBody LearningPermitBody body) {
        return R.ok(examRegistrationCommandService.updateLearningPermit(
                SecurityUtils.requireUser(), studentId, body.getIssueDate(), body.getExpireDate()));
    }

    @Data
    public static class RegBody {
        private Long venueId;
        private String venueName;
        @NotBlank private String examSubject;
        private LocalDate examDate;
        private String remark;
    }

    @Data
    public static class OfficialBookingBody {
        @NotBlank private String officialBookingStatus;
        private String officialReceiptNo;
    }

    @Data
    public static class LearningPermitBody {
        private LocalDate issueDate;
        private LocalDate expireDate;
    }
}
