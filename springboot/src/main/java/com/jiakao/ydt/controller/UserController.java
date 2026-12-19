package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.UserListVO;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.service.UserCommandService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 用户管理（管理员创建教练/学员账号）
 */
@RestController
@RequestMapping("/users")
@RequiredArgsConstructor
public class UserController {

    private final SysUserMapper userMapper;
    private final SysStudentMapper studentMapper;
    private final UserCommandService userCommandService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<Page<UserListVO>> page(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String roleCode,
            @RequestParam(required = false) String username) {
        SecurityUser su = SecurityUtils.requireUser();
        LambdaQueryWrapper<SysUser> q = new LambdaQueryWrapper<>();
        if (username != null && !username.isBlank()) {
            q.like(SysUser::getUsername, username);
        }
        if (roleCode != null && !roleCode.isBlank()) {
            q.eq(SysUser::getRoleCode, roleCode);
        }
        if (Roles.SCHOOL.equals(su.getRoleCode()) && su.getSchoolId() != null) {
            q.eq(SysUser::getSchoolId, su.getSchoolId());
        }
        q.orderByDesc(SysUser::getId);
        Page<SysUser> source = userMapper.selectPage(new Page<>(current, size), q);
        Page<UserListVO> result = new Page<>(source.getCurrent(), source.getSize(), source.getTotal());
        List<UserListVO> records = source.getRecords().stream().map(UserListVO::from).toList();
        List<Long> studentUserIds = records.stream()
                .filter(item -> Roles.STUDENT.equals(item.getRoleCode()) && item.getId() != null)
                .map(UserListVO::getId)
                .toList();
        if (!studentUserIds.isEmpty()) {
            List<SysStudent> students = studentMapper.selectList(new LambdaQueryWrapper<SysStudent>()
                    .in(SysStudent::getUserId, studentUserIds));
            if (students != null && !students.isEmpty()) {
                Map<Long, SysStudent> byUserId = students.stream()
                        .filter(st -> st.getUserId() != null)
                        .collect(Collectors.toMap(SysStudent::getUserId, st -> st, (a, b) -> a));
                for (UserListVO vo : records) {
                    SysStudent st = byUserId.get(vo.getId());
                    if (st != null) {
                        vo.setStudentRowId(st.getId());
                        vo.setLearningStage(st.getLearningStage());
                    }
                }
            }
        }
        result.setRecords(records);
        return R.ok(result);
    }

    @PostMapping("/coach")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<Void> createCoach(@Valid @RequestBody CreateCoachBody body) {
        userCommandService.createCoach(SecurityUtils.requireUser(), body);
        return R.ok();
    }

    @PostMapping("/student")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<Void> createStudent(@Valid @RequestBody CreateStudentBody body) {
        userCommandService.createStudent(SecurityUtils.requireUser(), body);
        return R.ok();
    }

    @PutMapping("/{id}/status")
    @PreAuthorize("hasRole('ADMIN')")
    public R<Void> status(@PathVariable Long id, @RequestParam int status) {
        SecurityUser su = SecurityUtils.requireUser();
        if (status == 0 && Objects.equals(su.getId(), id)) {
            throw new BusinessException("不能停用当前登录账号");
        }
        userCommandService.updateStatus(id, status);
        return R.ok();
    }

    @Data
    public static class CreateCoachBody {
        @NotBlank(message = "用户名不能为空") private String username;
        @NotBlank(message = "密码不能为空") private String password;
        private String phone;
        private String nickname;
        private Long schoolId;
        private String licenseNo;
        private String specialty;
        private String intro;
    }

    @Data
    public static class CreateStudentBody {
        @NotBlank(message = "用户名不能为空") private String username;
        @NotBlank(message = "密码不能为空") private String password;
        private String phone;
        private String nickname;
        private Long schoolId;
        private Long coachId;
        private String idCardNo;
    }
}
