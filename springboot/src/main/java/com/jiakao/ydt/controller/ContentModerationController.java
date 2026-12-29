package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.entity.BizContentReport;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.security.moderation.ContentModerationReportService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 内容举报提交、查询与管理员处置接口（§5.3 / AC-S1-10）。
 */
@RestController
@RequestMapping("/moderation/reports")
@RequiredArgsConstructor
public class ContentModerationController {

    private final ContentModerationReportService reportService;

    @PostMapping
    @PreAuthorize("isAuthenticated()")
    public R<BizContentReport> submit(@Valid @RequestBody ContentModerationReportService.CreateContentReportRequest req) {
        return R.ok(reportService.submitReport(SecurityUtils.requireUser(), req));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<Page<ContentModerationReportService.ContentReportVO>> list(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String targetType) {
        return R.ok(reportService.listReports(SecurityUtils.requireUser(), status, targetType, current, size));
    }

    @PutMapping("/{id}/handle")
    @PreAuthorize("hasRole('ADMIN')")
    public R<BizContentReport> handle(
            @PathVariable Long id,
            @RequestBody ContentModerationReportService.HandleContentReportRequest req) {
        return R.ok(reportService.handleReport(SecurityUtils.requireUser(), id, req));
    }
}
