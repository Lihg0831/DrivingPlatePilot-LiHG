package com.jiakao.ydt.alert.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.alert.dto.AlertPreferenceRequest;
import com.jiakao.ydt.alert.dto.AlertRemindRequest;
import com.jiakao.ydt.alert.dto.AlertUnreadCountVO;
import com.jiakao.ydt.alert.entity.BizAlertNotification;
import com.jiakao.ydt.alert.entity.SysAlertPreference;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.alert.sse.AlertSseHub;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 站内实时预警与提醒中心控制器（方案 A）。
 */
@RestController
@RequestMapping("/alerts")
@RequiredArgsConstructor
public class AlertNotificationController {

    private final AlertNotificationService alertService;
    private final AlertSseHub sseHub;

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public R<Page<BizAlertNotification>> list(
            @RequestParam(defaultValue = "ALL") String status,
            @RequestParam(required = false) String alertType,
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "20") long size) {
        SecurityUser su = SecurityUtils.requireUser();
        return R.ok(alertService.pageMyAlerts(su, status, alertType, current, size));
    }

    @GetMapping("/unread-count")
    @PreAuthorize("isAuthenticated()")
    public R<AlertUnreadCountVO> unreadCount() {
        SecurityUser su = SecurityUtils.requireUser();
        return R.ok(alertService.unreadCount(su));
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("isAuthenticated()")
    public SseEmitter stream() {
        SecurityUser su = SecurityUtils.requireUser();
        return sseHub.subscribe(su.getId());
    }

    @PutMapping("/{id}/read")
    @PreAuthorize("isAuthenticated()")
    public R<Void> markRead(@PathVariable Long id) {
        alertService.markRead(SecurityUtils.requireUser(), id);
        return R.ok();
    }

    @PutMapping("/read-all")
    @PreAuthorize("isAuthenticated()")
    public R<Void> markAllRead() {
        alertService.markAllRead(SecurityUtils.requireUser());
        return R.ok();
    }

    @PostMapping("/remind")
    @PreAuthorize("hasAnyRole('SCHOOL','COACH')")
    public R<BizAlertNotification> remind(@Valid @RequestBody AlertRemindRequest req) {
        return R.ok(alertService.sendManualReminder(SecurityUtils.requireUser(), req));
    }

    @GetMapping("/preferences")
    @PreAuthorize("hasAnyRole('SCHOOL','COACH')")
    public R<SysAlertPreference> getPreferences() {
        return R.ok(alertService.getPreferences(SecurityUtils.requireUser()));
    }

    @PutMapping("/preferences")
    @PreAuthorize("hasAnyRole('SCHOOL','COACH')")
    public R<SysAlertPreference> updatePreferences(@Valid @RequestBody AlertPreferenceRequest req) {
        return R.ok(alertService.updatePreferences(SecurityUtils.requireUser(), req));
    }
}
