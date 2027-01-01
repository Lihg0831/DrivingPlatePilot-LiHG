package com.jiakao.ydt.extnotify.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.extnotify.dto.ExternalReminderPrefRequest;
import com.jiakao.ydt.extnotify.dto.ExternalReminderPrefVO;
import com.jiakao.ydt.extnotify.dto.ExternalReminderScanSummaryVO;
import com.jiakao.ydt.extnotify.dto.ExternalReminderTestResultVO;
import com.jiakao.ydt.extnotify.entity.BizExternalReminderLog;
import com.jiakao.ydt.extnotify.service.ExternalReminderService;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.security.audit.AuditLog;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 站外邮件 / Webhook 日程提醒接口（订阅配置、脱敏日志查询、手动测试与管理员触发扫描）。
 */
@RestController
@RequestMapping("/external-reminders")
@RequiredArgsConstructor
public class ExternalReminderController {

    private final ExternalReminderService externalReminderService;

    @GetMapping("/preferences")
    @PreAuthorize("isAuthenticated()")
    public R<ExternalReminderPrefVO> getPreferences() {
        return R.ok(externalReminderService.getPreferences(SecurityUtils.requireUser()));
    }

    @PutMapping("/preferences")
    @PreAuthorize("isAuthenticated()")
    @AuditLog(
            module = "NOTIFICATION",
            action = "EXTERNAL_REMINDER_PREF_UPDATE",
            resourceType = "EXTERNAL_REMINDER_PREF",
            summary = "更新站外提醒订阅偏好")
    public R<ExternalReminderPrefVO> updatePreferences(@RequestBody ExternalReminderPrefRequest request) {
        return R.ok(externalReminderService.updatePreferences(SecurityUtils.requireUser(), request));
    }

    @GetMapping("/logs")
    @PreAuthorize("isAuthenticated()")
    public R<Page<BizExternalReminderLog>> listLogs(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size) {
        return R.ok(externalReminderService.listLogs(SecurityUtils.requireUser(), current, size));
    }

    @PostMapping("/test")
    @PreAuthorize("isAuthenticated()")
    public R<ExternalReminderTestResultVO> sendTest() {
        return R.ok(externalReminderService.sendTestReminder(SecurityUtils.requireUser()));
    }

    @PostMapping("/scan-now")
    @PreAuthorize("hasRole('ADMIN')")
    @AuditLog(
            module = "NOTIFICATION",
            action = "EXTERNAL_REMINDER_SCAN",
            resourceType = "EXTERNAL_REMINDER",
            summary = "管理员手动触发站外提醒扫描")
    public R<ExternalReminderScanSummaryVO> scanNow() {
        return R.ok(externalReminderService.scanAndDispatch(true));
    }
}
