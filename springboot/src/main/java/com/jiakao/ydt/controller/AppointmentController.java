package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.AvailableSlotVO;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.extnotify.ics.IcsCalendarBuilder;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.service.AppointmentCommandService;
import com.jiakao.ydt.service.CoachScheduleService;
import com.jiakao.ydt.service.UserDisplayService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.lang.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 练车预约
 */
@RestController
@RequestMapping("/appointments")
public class AppointmentController {

    private final BizAppointmentMapper appointmentMapper;
    private final SysStudentMapper studentMapper;
    private final SysCoachMapper coachMapper;
    private final UserDisplayService userDisplayService;
    private final AppointmentCommandService appointmentCommandService;
    @Nullable
    private final CoachScheduleService coachScheduleService;
    @Nullable
    private final SysSchoolMapper schoolMapper;
    private final IcsCalendarBuilder icsCalendarBuilder;

    @Autowired
    public AppointmentController(
            BizAppointmentMapper appointmentMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            UserDisplayService userDisplayService,
            AppointmentCommandService appointmentCommandService,
            ObjectProvider<CoachScheduleService> coachScheduleServiceProvider,
            ObjectProvider<SysSchoolMapper> schoolMapperProvider,
            ObjectProvider<IcsCalendarBuilder> icsCalendarBuilderProvider) {
        this(
                appointmentMapper,
                studentMapper,
                coachMapper,
                userDisplayService,
                appointmentCommandService,
                coachScheduleServiceProvider == null ? null : coachScheduleServiceProvider.getIfAvailable(),
                schoolMapperProvider == null ? null : schoolMapperProvider.getIfAvailable(),
                icsCalendarBuilderProvider == null ? null : icsCalendarBuilderProvider.getIfAvailable());
    }

    public AppointmentController(
            BizAppointmentMapper appointmentMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            UserDisplayService userDisplayService,
            AppointmentCommandService appointmentCommandService,
            ObjectProvider<CoachScheduleService> coachScheduleServiceProvider) {
        this(
                appointmentMapper,
                studentMapper,
                coachMapper,
                userDisplayService,
                appointmentCommandService,
                coachScheduleServiceProvider == null ? null : coachScheduleServiceProvider.getIfAvailable(),
                null,
                null);
    }

    /** Backwards-compatible 5-arg constructor for existing unit tests. */
    public AppointmentController(
            BizAppointmentMapper appointmentMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            UserDisplayService userDisplayService,
            AppointmentCommandService appointmentCommandService) {
        this(appointmentMapper, studentMapper, coachMapper, userDisplayService, appointmentCommandService, (CoachScheduleService) null);
    }

    public AppointmentController(
            BizAppointmentMapper appointmentMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            UserDisplayService userDisplayService,
            AppointmentCommandService appointmentCommandService,
            @Nullable CoachScheduleService coachScheduleService) {
        this(appointmentMapper, studentMapper, coachMapper, userDisplayService, appointmentCommandService,
                coachScheduleService, null, null);
    }

    public AppointmentController(
            BizAppointmentMapper appointmentMapper,
            SysStudentMapper studentMapper,
            SysCoachMapper coachMapper,
            UserDisplayService userDisplayService,
            AppointmentCommandService appointmentCommandService,
            @Nullable CoachScheduleService coachScheduleService,
            @Nullable SysSchoolMapper schoolMapper,
            @Nullable IcsCalendarBuilder icsCalendarBuilder) {
        this.appointmentMapper = appointmentMapper;
        this.studentMapper = studentMapper;
        this.coachMapper = coachMapper;
        this.userDisplayService = userDisplayService;
        this.appointmentCommandService = appointmentCommandService;
        this.coachScheduleService = coachScheduleService;
        this.schoolMapper = schoolMapper;
        this.icsCalendarBuilder = icsCalendarBuilder != null ? icsCalendarBuilder : new IcsCalendarBuilder();
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public R<Page<BizAppointment>> page(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String status) {
        validatePage(current, size);
        SecurityUser u = SecurityUtils.requireUser();
        LambdaQueryWrapper<BizAppointment> q = new LambdaQueryWrapper<>();
        if (Roles.STUDENT.equals(u.getRoleCode())) {
            SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>().eq(SysStudent::getUserId, u.getId()));
            if (st == null) {
                return R.ok(new Page<>(current, size));
            }
            q.eq(BizAppointment::getStudentId, st.getId());
        } else if (Roles.COACH.equals(u.getRoleCode())) {
            SysCoach coach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>().eq(SysCoach::getUserId, u.getId()));
            if (coach == null) {
                return R.ok(new Page<>(current, size));
            }
            q.eq(BizAppointment::getCoachId, coach.getId());
        } else if (Roles.SCHOOL.equals(u.getRoleCode()) && u.getSchoolId() != null) {
            q.eq(BizAppointment::getSchoolId, u.getSchoolId());
        }
        if (status != null && !status.isBlank()) {
            q.eq(BizAppointment::getStatus, AppointmentCommandService.normalizeStatus(status));
        }
        q.orderByDesc(BizAppointment::getAppointmentTime);
        Page<BizAppointment> page = appointmentMapper.selectPage(new Page<>(current, size), q);
        userDisplayService.fillAppointmentParties(page.getRecords());
        return R.ok(page);
    }

    @GetMapping("/available-slots")
    @PreAuthorize("hasAnyRole('STUDENT','COACH','SCHOOL','ADMIN')")
    public R<List<AvailableSlotVO>> availableSlots(
            @RequestParam Long coachId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false, defaultValue = "120") Integer durationMinutes) {
        if (coachScheduleService == null) {
            return R.ok(List.of());
        }
        return R.ok(coachScheduleService.listAvailableSlots(
                SecurityUtils.requireUser(), coachId, date, durationMinutes));
    }

    @PostMapping
    @PreAuthorize("hasRole('STUDENT')")
    public R<Void> create(@Valid @RequestBody ApptBody body) {
        appointmentCommandService.create(SecurityUtils.requireUser(), body);
        return R.ok();
    }

    @PutMapping("/{id}/status")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL','COACH','STUDENT')")
    public R<Void> status(@PathVariable Long id, @RequestParam String status) {
        appointmentCommandService.updateStatus(SecurityUtils.requireUser(), id, status);
        return R.ok();
    }

    @GetMapping("/{id}/ics")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<byte[]> exportIcs(@PathVariable Long id) {
        SecurityUser u = SecurityUtils.requireUser();
        BizAppointment appt = appointmentMapper.selectById(id);
        if (appt == null) {
            throw new BusinessException(404, "预约记录不存在");
        }
        verifyAppointmentIcsOwnership(u, appt);

        String status = AppointmentCommandService.normalizeStatus(appt.getStatus());
        if ("CANCELLED".equals(status)
                || (!"BOOKED".equals(status) && !"CHECKED_IN".equals(status) && !"COMPLETED".equals(status))) {
            throw new BusinessException(400, "已取消或不可用状态的预约不支持导出日程");
        }
        if (appt.getAppointmentTime() == null) {
            throw new BusinessException(400, "预约时间缺失，无法导出日程");
        }

        if (userDisplayService != null) {
            userDisplayService.fillAppointmentParties(List.of(appt));
        }
        SysSchool school = (schoolMapper != null && appt.getSchoolId() != null)
                ? schoolMapper.selectById(appt.getSchoolId())
                : null;
        byte[] payload = icsCalendarBuilder.buildAppointmentIcs(
                appt,
                school != null ? school.getName() : null,
                school != null ? school.getAddress() : null);

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/calendar; charset=utf-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"appointment-" + appt.getId() + ".ics\"")
                .header("X-Content-Type-Options", "nosniff")
                .body(payload);
    }

    private void verifyAppointmentIcsOwnership(SecurityUser u, BizAppointment appt) {
        if (Roles.ADMIN.equals(u.getRoleCode())) {
            return;
        }
        if (Roles.STUDENT.equals(u.getRoleCode())) {
            SysStudent st = studentMapper.selectOne(
                    new LambdaQueryWrapper<SysStudent>().eq(SysStudent::getUserId, u.getId()));
            if (st == null || !st.getId().equals(appt.getStudentId())) {
                throw new BusinessException(403, "无权限导出他人预约日程");
            }
            return;
        }
        if (Roles.COACH.equals(u.getRoleCode())) {
            SysCoach coach = coachMapper.selectOne(
                    new LambdaQueryWrapper<SysCoach>().eq(SysCoach::getUserId, u.getId()));
            if (coach == null || !coach.getId().equals(appt.getCoachId())) {
                throw new BusinessException(403, "无权限导出他人预约日程");
            }
            return;
        }
        if (Roles.SCHOOL.equals(u.getRoleCode())) {
            if (u.getSchoolId() == null || !u.getSchoolId().equals(appt.getSchoolId())) {
                throw new BusinessException(403, "无权限导出非本校预约日程");
            }
            return;
        }
        throw new BusinessException(403, "无权限导出预约日程");
    }

    private void validatePage(long current, long size) {
        if (current < 1 || size < 1 || size > 100) {
            throw new BusinessException("分页参数必须满足 current>=1 且 size 在 1 到 100 之间");
        }
    }

    @Data
    public static class ApptBody {
        @NotNull private Long coachId;
        @NotNull private String subjectType;
        @NotNull private LocalDateTime appointmentTime;
        private String remark;
        /** 可选预约时长（分钟：60/90/120/180，缺省 120） */
        private Integer durationMinutes;
        /** 可选指定教练车 ID */
        private Long vehicleId;
    }
}
