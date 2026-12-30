package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.OnboardingAuditRequest;
import com.jiakao.ydt.dto.UserListVO;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.service.OnboardingAuditService;
import com.jiakao.ydt.service.UserCommandService;
import com.jiakao.ydt.storage.MediaStorageService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 用户管理（管理员/驾校管理教练与学员账号及教练入驻审核）
 */
@RestController
@RequestMapping("/users")
@RequiredArgsConstructor
public class UserController {

    private final SysUserMapper userMapper;
    private final SysStudentMapper studentMapper;
    private final UserCommandService userCommandService;
    @Autowired(required = false)
    private SysSchoolMapper schoolMapper;
    @Autowired(required = false)
    private SysCoachMapper coachMapper;
    @Autowired(required = false)
    private OnboardingAuditService onboardingAuditService;
    @Autowired(required = false)
    private MediaStorageService mediaStorageService;

    /** Backwards-compatible 4-arg overload for direct controller unit tests. */
    public R<Page<UserListVO>> page(long current, long size, String roleCode, String username) {
        return page(current, size, roleCode, username, null);
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<Page<UserListVO>> page(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String roleCode,
            @RequestParam(required = false) String username,
            @RequestParam(required = false) String auditStatus) {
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
        if (auditStatus != null && !auditStatus.isBlank() && coachMapper != null) {
            String normalizedAudit = auditStatus.trim().toUpperCase(Locale.ROOT);
            LambdaQueryWrapper<SysCoach> coachFilter = new LambdaQueryWrapper<>();
            if (Roles.SCHOOL.equals(su.getRoleCode()) && su.getSchoolId() != null) {
                coachFilter.eq(SysCoach::getSchoolId, su.getSchoolId());
            }
            if (OnboardingAuditService.STATUS_APPROVED.equals(normalizedAudit)) {
                coachFilter.and(w -> w.eq(SysCoach::getAuditStatus, OnboardingAuditService.STATUS_APPROVED)
                        .or()
                        .isNull(SysCoach::getAuditStatus));
            } else {
                coachFilter.eq(SysCoach::getAuditStatus, normalizedAudit);
            }
            List<SysCoach> matchedCoaches = coachMapper.selectList(coachFilter);
            List<Long> matchedUserIds = matchedCoaches == null ? List.of() : matchedCoaches.stream()
                    .map(SysCoach::getUserId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            if (matchedUserIds.isEmpty()) {
                Page<UserListVO> empty = new Page<>(current, size, 0);
                empty.setRecords(List.of());
                return R.ok(empty);
            }
            q.eq(SysUser::getRoleCode, Roles.COACH).in(SysUser::getId, matchedUserIds);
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
                Set<Long> coachIds = students.stream()
                        .map(SysStudent::getCoachId)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet());
                Map<Long, String> coachNameById = new HashMap<>();
                if (!coachIds.isEmpty() && coachMapper != null) {
                    List<SysCoach> coaches = coachMapper.selectBatchIds(coachIds);
                    if (coaches != null && !coaches.isEmpty()) {
                        Set<Long> coachUserIds = coaches.stream()
                                .map(SysCoach::getUserId)
                                .filter(Objects::nonNull)
                                .collect(Collectors.toSet());
                        Map<Long, SysUser> coachUsers = new HashMap<>();
                        if (!coachUserIds.isEmpty()) {
                            List<SysUser> loadedCoachUsers = userMapper.selectBatchIds(coachUserIds);
                            if (loadedCoachUsers != null) {
                                for (SysUser cu : loadedCoachUsers) {
                                    if (cu != null && cu.getId() != null) coachUsers.put(cu.getId(), cu);
                                }
                            }
                        }
                        for (SysCoach c : coaches) {
                            if (c != null && c.getId() != null) {
                                SysUser cu = coachUsers.get(c.getUserId());
                                if (cu != null) {
                                    String name = (cu.getNickname() != null && !cu.getNickname().isBlank())
                                            ? cu.getNickname().trim() : cu.getUsername();
                                    coachNameById.put(c.getId(), name);
                                }
                            }
                        }
                    }
                }
                for (UserListVO vo : records) {
                    SysStudent st = byUserId.get(vo.getId());
                    if (st != null) {
                        vo.setStudentRowId(st.getId());
                        vo.setLearningStage(st.getLearningStage());
                        vo.setCoachId(st.getCoachId());
                        if (st.getCoachId() != null) {
                            vo.setCoachNickname(coachNameById.get(st.getCoachId()));
                        }
                    }
                }
            }
        }
        List<Long> coachRoleUserIds = records.stream()
                .filter(item -> Roles.COACH.equals(item.getRoleCode()) && item.getId() != null)
                .map(UserListVO::getId)
                .toList();
        if (!coachRoleUserIds.isEmpty() && coachMapper != null) {
            List<SysCoach> coachRows = coachMapper.selectList(new LambdaQueryWrapper<SysCoach>()
                    .in(SysCoach::getUserId, coachRoleUserIds));
            if (coachRows != null && !coachRows.isEmpty()) {
                Map<Long, SysCoach> coachByUserId = coachRows.stream()
                        .filter(c -> c != null && c.getUserId() != null)
                        .collect(Collectors.toMap(SysCoach::getUserId, c -> c, (a, b) -> a));
                for (UserListVO vo : records) {
                    SysCoach c = coachByUserId.get(vo.getId());
                    if (c != null) {
                        vo.setCoachId(c.getId());
                        vo.setAuditStatus(OnboardingAuditService.normalizeAuditStatus(c.getAuditStatus()));
                        vo.setAuditRemark(c.getAuditRemark());
                        vo.setInvitedByCode(c.getInvitedByCode());
                        if (mediaStorageService != null && c.getLicenseAttachmentFileId() != null) {
                            vo.setLicenseAttachmentUrl(
                                    mediaStorageService.buildSignedPrivateUrl(c.getLicenseAttachmentFileId()));
                        }
                    }
                }
            }
        }
        Set<Long> schoolIds = records.stream()
                .map(UserListVO::getSchoolId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (!schoolIds.isEmpty() && schoolMapper != null) {
            List<SysSchool> schools = schoolMapper.selectBatchIds(schoolIds);
            if (schools != null && !schools.isEmpty()) {
                Map<Long, String> schoolNameById = schools.stream()
                        .filter(s -> s != null && s.getId() != null)
                        .collect(Collectors.toMap(SysSchool::getId, s -> s.getName() != null ? s.getName() : "", (a, b) -> a));
                for (UserListVO vo : records) {
                    if (vo.getSchoolId() != null) {
                        vo.setSchoolName(schoolNameById.get(vo.getSchoolId()));
                    }
                }
            }
        }
        result.setRecords(records);
        return R.ok(result);
    }

    @PutMapping("/coaches/{coachId}/audit")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<SysCoach> auditCoach(@PathVariable Long coachId, @Valid @RequestBody OnboardingAuditRequest req) {
        return R.ok(onboardingAuditService.auditCoach(SecurityUtils.requireUser(), coachId, req));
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
