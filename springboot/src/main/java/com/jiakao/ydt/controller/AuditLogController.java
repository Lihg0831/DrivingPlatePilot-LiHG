package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysAuditLog;
import com.jiakao.ydt.mapper.SysAuditLogMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/**
 * 通用操作审计日志查询（§5.2 / AC-S1-09）：
 * {@code ADMIN} 查全平台，{@code SCHOOL} 强制隔离仅查本校 {@code operator_school_id}。
 */
@RestController
@RequestMapping("/audit-logs")
@RequiredArgsConstructor
public class AuditLogController {

    private static final DateTimeFormatter SPACE_DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final SysAuditLogMapper auditLogMapper;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<Page<SysAuditLog>> page(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String module,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String operatorUsername,
            @RequestParam(required = false) String result,
            @RequestParam(required = false) String startTime,
            @RequestParam(required = false) String endTime) {
        SecurityUser su = SecurityUtils.requireUser();
        boolean isAdmin = Roles.ADMIN.equals(su.getRoleCode());
        boolean isSchool = Roles.SCHOOL.equals(su.getRoleCode());
        if (!isAdmin && !isSchool) {
            throw new BusinessException(403, "仅管理员与驾校可查询操作审计日志");
        }
        if (isSchool && su.getSchoolId() == null) {
            throw new BusinessException(403, "驾校身份未绑定组织范围");
        }

        long safeCurrent = Math.max(1L, current);
        long safeSize = Math.max(1L, Math.min(100L, size));

        LambdaQueryWrapper<SysAuditLog> q = new LambdaQueryWrapper<>();
        if (isSchool) {
            q.eq(SysAuditLog::getOperatorSchoolId, su.getSchoolId());
        }
        if (module != null && !module.isBlank() && !"ALL".equalsIgnoreCase(module.trim())) {
            q.eq(SysAuditLog::getModule, module.trim().toUpperCase(Locale.ROOT));
        }
        if (action != null && !action.isBlank()) {
            q.like(SysAuditLog::getAction, action.trim().toUpperCase(Locale.ROOT));
        }
        if (operatorUsername != null && !operatorUsername.isBlank()) {
            q.like(SysAuditLog::getOperatorUsername, operatorUsername.trim());
        }
        if (result != null && !result.isBlank() && !"ALL".equalsIgnoreCase(result.trim())) {
            q.eq(SysAuditLog::getResult, result.trim().toUpperCase(Locale.ROOT));
        }
        LocalDateTime start = parseFlexibleDateTime(startTime, false);
        LocalDateTime end = parseFlexibleDateTime(endTime, true);
        if (start != null) {
            q.ge(SysAuditLog::getCreateTime, start);
        }
        if (end != null) {
            q.le(SysAuditLog::getCreateTime, end);
        }
        q.orderByDesc(SysAuditLog::getCreateTime).orderByDesc(SysAuditLog::getId);
        return R.ok(auditLogMapper.selectPage(new Page<>(safeCurrent, safeSize), q));
    }

    private static LocalDateTime parseFlexibleDateTime(String raw, boolean endOfDayIfDateOnly) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String text = raw.trim();
        try {
            if (text.length() == 10) {
                LocalDate d = LocalDate.parse(text);
                return endOfDayIfDateOnly ? d.atTime(23, 59, 59) : d.atStartOfDay();
            }
            if (text.contains("T")) {
                return LocalDateTime.parse(text);
            }
            return LocalDateTime.parse(text, SPACE_DATE_TIME);
        } catch (DateTimeParseException ex) {
            throw new BusinessException(400, "时间格式不正确，请使用 yyyy-MM-dd 或 yyyy-MM-dd HH:mm:ss");
        }
    }
}
