package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.service.TrainingCommandService;
import com.jiakao.ydt.service.UserDisplayService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 培训 / 签到记录
 */
@RestController
@RequestMapping("/trainings")
@RequiredArgsConstructor
public class TrainingController {

    private final BizTrainingMapper trainingMapper;
    private final SysStudentMapper studentMapper;
    private final SysCoachMapper coachMapper;
    private final UserDisplayService userDisplayService;
    private final TrainingCommandService trainingCommandService;

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public R<Page<BizTraining>> page(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size) {
        validatePage(current, size);
        SecurityUser u = SecurityUtils.requireUser();
        LambdaQueryWrapper<BizTraining> q = new LambdaQueryWrapper<>();
        if (Roles.STUDENT.equals(u.getRoleCode())) {
            SysStudent st = studentMapper.selectOne(new LambdaQueryWrapper<SysStudent>().eq(SysStudent::getUserId, u.getId()));
            if (st == null) {
                return R.ok(new Page<>(current, size));
            }
            q.eq(BizTraining::getStudentId, st.getId());
        } else if (Roles.COACH.equals(u.getRoleCode())) {
            SysCoach c = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>().eq(SysCoach::getUserId, u.getId()));
            if (c == null) {
                return R.ok(new Page<>(current, size));
            }
            q.eq(BizTraining::getCoachId, c.getId());
        } else if (Roles.SCHOOL.equals(u.getRoleCode())) {
            if (u.getSchoolId() == null) {
                throw new BusinessException("驾校身份未绑定组织范围");
            }
            q.eq(BizTraining::getSchoolId, u.getSchoolId());
        }
        q.orderByDesc(BizTraining::getTrainingDate);
        Page<BizTraining> page = trainingMapper.selectPage(new Page<>(current, size), q);
        userDisplayService.fillTrainingParties(page.getRecords());
        return R.ok(page);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL','COACH')")
    public R<Void> create(@Valid @RequestBody TrainingBody body) {
        trainingCommandService.create(SecurityUtils.requireUser(), body);
        return R.ok();
    }

    private void validatePage(long current, long size) {
        if (current < 1 || size < 1 || size > 100) {
            throw new BusinessException("分页参数必须满足 current>=1 且 size 在 1 到 100 之间");
        }
    }

    @Data
    public static class TrainingBody {
        private Long appointmentId;
        @NotNull private Long studentId;
        private Long coachId;
        @NotNull private String subjectType;
        @NotNull private LocalDate trainingDate;
        private LocalDateTime checkInTime;
        private BigDecimal durationHours;
        private String content;
        private Integer score;
    }
}
