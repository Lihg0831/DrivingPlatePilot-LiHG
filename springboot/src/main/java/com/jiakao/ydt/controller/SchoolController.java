package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.dto.OnboardingAuditRequest;
import com.jiakao.ydt.dto.SchoolPublicCardVO;
import com.jiakao.ydt.dto.SchoolPublicDetailVO;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.service.OnboardingAuditService;
import com.jiakao.ydt.service.SchoolCommandService;
import com.jiakao.ydt.service.SchoolQueryService;
import com.jiakao.ydt.storage.MediaStorageService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

@RestController
@RequestMapping("/schools")
@RequiredArgsConstructor
public class SchoolController {

    private final SysSchoolMapper schoolMapper;
    private final SchoolQueryService schoolQueryService;
    private final SchoolCommandService schoolCommandService;
    @Autowired(required = false)
    private OnboardingAuditService onboardingAuditService;
    @Autowired(required = false)
    private MediaStorageService mediaStorageService;

    @GetMapping("/public/list")
    public R<List<SysSchool>> publicList() {
        return R.ok(schoolQueryService.publicList());
    }

    @GetMapping("/public/rankings")
    public R<List<SchoolPublicCardVO>> publicRankings() {
        return R.ok(schoolQueryService.publicRankings());
    }

    @GetMapping("/public/{id}/detail")
    public R<SchoolPublicDetailVO> publicDetail(@PathVariable Long id) {
        return R.ok(schoolQueryService.publicDetail(id));
    }

    /** Backwards-compatible 2-arg overload for direct controller unit tests. */
    public R<Page<SysSchool>> page(long current, long size) {
        return page(current, size, null);
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public R<Page<SysSchool>> page(@RequestParam(defaultValue = "1") long current,
                                   @RequestParam(defaultValue = "10") long size,
                                   @RequestParam(required = false) String auditStatus) {
        LambdaQueryWrapper<SysSchool> q = new LambdaQueryWrapper<>();
        if (auditStatus != null && !auditStatus.isBlank()) {
            String normalized = auditStatus.trim().toUpperCase(Locale.ROOT);
            if (OnboardingAuditService.STATUS_APPROVED.equals(normalized)) {
                q.and(w -> w.eq(SysSchool::getAuditStatus, OnboardingAuditService.STATUS_APPROVED)
                        .or()
                        .isNull(SysSchool::getAuditStatus));
            } else {
                q.eq(SysSchool::getAuditStatus, normalized);
            }
        }
        q.orderByDesc(SysSchool::getId);
        Page<SysSchool> page = schoolMapper.selectPage(new Page<>(current, size), q);
        if (page != null && page.getRecords() != null) {
            for (SysSchool item : page.getRecords()) {
                if (item != null && (item.getAuditStatus() == null || item.getAuditStatus().isBlank())) {
                    item.setAuditStatus(OnboardingAuditService.STATUS_APPROVED);
                }
                if (item != null && mediaStorageService != null && item.getLicenseAttachmentFileId() != null) {
                    item.setLicenseAttachmentUrl(
                            mediaStorageService.buildSignedPrivateUrl(item.getLicenseAttachmentFileId()));
                }
            }
        }
        return R.ok(page);
    }

    @PutMapping("/{id}/audit")
    @PreAuthorize("hasRole('ADMIN')")
    public R<SysSchool> audit(@PathVariable Long id, @Valid @RequestBody OnboardingAuditRequest req) {
        return R.ok(onboardingAuditService.auditSchool(SecurityUtils.requireUser(), id, req));
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public R<Void> create(@Valid @RequestBody CreateSchoolBody body) {
        schoolCommandService.create(body);
        return R.ok();
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public R<Void> update(@PathVariable Long id, @RequestBody SysSchool school) {
        schoolCommandService.update(id, school);
        return R.ok();
    }

    @Data
    public static class CreateSchoolBody {
        @NotBlank(message = "驾校名称不能为空") private String name;
        private String city;
        private String shortName;
        private String licenseNo;
        private String address;
        private String contactPhone;
        private String contactEmail;
        private String contactName;
        private String workHours;
        private BigDecimal priceC1;
        private BigDecimal priceC2;
        @NotBlank(message = "登录名不能为空") private String username;
        @NotBlank(message = "登录密码不能为空") private String password;
    }
}
