package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.ExamPolicyProperties;
import com.jiakao.ydt.dto.SchoolExamPolicyRequest;
import com.jiakao.ydt.dto.SchoolExamPolicyVO;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.security.audit.AuditLog;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * 驾校 162 号令实操学时策略配置接口（包 2 §4.2）。
 */
@RestController
@RequestMapping("/schools/my/exam-policy")
@RequiredArgsConstructor
public class SchoolExamPolicyController {

    private static final BigDecimal MAX_CONFIGURED_HOURS = new BigDecimal("200.0");

    private final SysSchoolMapper schoolMapper;
    private final ExamPolicyProperties examPolicyProperties;

    @GetMapping
    @PreAuthorize("hasAnyRole('SCHOOL','ADMIN')")
    public R<SchoolExamPolicyVO> getPolicy(@RequestParam(required = false) Long schoolId) {
        SecurityUser user = SecurityUtils.requireUser();
        Long targetSchoolId = resolveTargetSchoolId(user, schoolId, false);
        if (targetSchoolId == null) {
            return R.ok(buildVo(null));
        }
        SysSchool school = schoolMapper.selectById(targetSchoolId);
        if (school == null) {
            throw new BusinessException(404, "驾校不存在");
        }
        return R.ok(buildVo(school));
    }

    @PutMapping
    @PreAuthorize("hasAnyRole('SCHOOL','ADMIN')")
    @AuditLog(
            module = "SCHOOL",
            action = "EXAM_POLICY_UPDATE",
            resourceType = "SCHOOL",
            resourceIdSpel = "#schoolId != null ? #schoolId : ''",
            summary = "更新驾校 162 号令实操学时策略")
    @Transactional(rollbackFor = Exception.class)
    public R<SchoolExamPolicyVO> updatePolicy(
            @RequestParam(required = false) Long schoolId,
            @Valid @RequestBody SchoolExamPolicyRequest req) {
        SecurityUser user = SecurityUtils.requireUser();
        Long targetSchoolId = resolveTargetSchoolId(user, schoolId, true);
        SysSchool school = schoolMapper.selectById(targetSchoolId);
        if (school == null) {
            throw new BusinessException(404, "驾校不存在");
        }

        BigDecimal minSub2 = normalizeHours(req != null ? req.getMinHoursSubject2() : null, "科目二最低学时");
        BigDecimal minSub3 = normalizeHours(req != null ? req.getMinHoursSubject3() : null, "科目三最低学时");
        int strictFlag = req != null && Boolean.TRUE.equals(req.getStrictHoursEnforcement()) ? 1 : 0;

        schoolMapper.update(null, new LambdaUpdateWrapper<SysSchool>()
                .eq(SysSchool::getId, targetSchoolId)
                .set(SysSchool::getMinHoursSubject2, minSub2)
                .set(SysSchool::getMinHoursSubject3, minSub3)
                .set(SysSchool::getStrictHoursEnforcement, strictFlag));

        school.setMinHoursSubject2(minSub2);
        school.setMinHoursSubject3(minSub3);
        school.setStrictHoursEnforcement(strictFlag);
        return R.ok(buildVo(school));
    }

    private Long resolveTargetSchoolId(SecurityUser user, Long requestedSchoolId, boolean requiredForAdmin) {
        if (Roles.SCHOOL.equals(user.getRoleCode())) {
            if (user.getSchoolId() == null) {
                throw new BusinessException(403, "当前驾校账号未绑定驾校");
            }
            if (requestedSchoolId != null && !Objects.equals(requestedSchoolId, user.getSchoolId())) {
                throw new BusinessException(403, "无权访问或修改其他驾校学时策略");
            }
            return user.getSchoolId();
        }
        if (Roles.ADMIN.equals(user.getRoleCode())) {
            if (requestedSchoolId == null && requiredForAdmin) {
                throw new BusinessException(400, "管理员修改学时策略时必须指定 schoolId");
            }
            return requestedSchoolId;
        }
        throw new BusinessException(403, "无权限操作驾校学时策略");
    }

    private static BigDecimal normalizeHours(BigDecimal raw, String label) {
        if (raw == null) {
            return null;
        }
        if (raw.compareTo(BigDecimal.ZERO) < 0 || raw.compareTo(MAX_CONFIGURED_HOURS) > 0) {
            throw new BusinessException(400, label + "必须在 0 到 " + MAX_CONFIGURED_HOURS + " 之间");
        }
        return raw.setScale(1, RoundingMode.HALF_UP);
    }

    private SchoolExamPolicyVO buildVo(SysSchool school) {
        ExamPolicyProperties props = examPolicyProperties == null ? new ExamPolicyProperties() : examPolicyProperties;
        BigDecimal defaultSub2 = safeDefault(props.getDefaultMinHoursSubject2(), new BigDecimal("16.0"));
        BigDecimal defaultSub3 = safeDefault(props.getDefaultMinHoursSubject3(), new BigDecimal("24.0"));
        BigDecimal customSub2 = school != null ? school.getMinHoursSubject2() : null;
        BigDecimal customSub3 = school != null ? school.getMinHoursSubject3() : null;
        boolean strict = school != null && Integer.valueOf(1).equals(school.getStrictHoursEnforcement());
        return new SchoolExamPolicyVO(
                school != null ? school.getId() : null,
                school != null ? school.getName() : null,
                customSub2,
                customSub3,
                customSub2 != null ? customSub2 : defaultSub2,
                customSub3 != null ? customSub3 : defaultSub3,
                defaultSub2,
                defaultSub3,
                strict,
                props.isDecree162EnforcementEnabled(),
                Math.max(1, props.getPermitValidityYears()),
                Math.max(1, props.getMaxPracticalAttempts())
        );
    }

    private static BigDecimal safeDefault(BigDecimal configured, BigDecimal fallback) {
        return configured != null ? configured.setScale(1, RoundingMode.HALF_UP) : fallback;
    }
}
