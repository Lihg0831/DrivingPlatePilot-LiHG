package com.jiakao.ydt.billing.controller;

import com.jiakao.ydt.billing.dto.TrainingPackageSaveRequest;
import com.jiakao.ydt.billing.dto.TrainingPackageVO;
import com.jiakao.ydt.billing.service.TrainingPackageService;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.security.audit.AuditLog;
import com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 驾校班型套餐公开浏览与管理端 CRUD 控制器（包 3 §4.1 / §5）。
 */
@RestController
public class TrainingPackageController {

    private final TrainingPackageService packageService;
    private final PublicRateLimitGuard publicRateLimitGuard;

    @Autowired
    public TrainingPackageController(
            TrainingPackageService packageService,
            @Autowired(required = false) PublicRateLimitGuard publicRateLimitGuard) {
        this.packageService = packageService;
        this.publicRateLimitGuard = publicRateLimitGuard;
    }

    public TrainingPackageController(TrainingPackageService packageService) {
        this(packageService, null);
    }

    @GetMapping("/packages/public")
    public R<List<TrainingPackageVO>> listPublic(
            @RequestParam(required = false) Long schoolId,
            @RequestParam(required = false) String licenseType,
            HttpServletRequest request) {
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkPublicPackages(request);
        }
        return R.ok(packageService.listPublic(schoolId, licenseType));
    }

    @GetMapping("/packages/public/{id}")
    public R<TrainingPackageVO> getPublicDetail(@PathVariable Long id, HttpServletRequest request) {
        if (publicRateLimitGuard != null) {
            publicRateLimitGuard.checkPublicPackages(request);
        }
        return R.ok(packageService.getPublicDetail(id));
    }

    @GetMapping("/billing/packages")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL','STUDENT')")
    public R<List<TrainingPackageVO>> list(
            @RequestParam(required = false) Long schoolId,
            @RequestParam(required = false) String licenseType,
            @RequestParam(required = false) String status) {
        return R.ok(packageService.listForActor(SecurityUtils.requireUser(), schoolId, licenseType, status));
    }

    @PostMapping("/billing/packages")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    @AuditLog(
            module = "BILLING",
            action = "PACKAGE_CREATE",
            resourceType = "TRAINING_PACKAGE",
            resourceIdSpel = "#result?.data?.id",
            summarySpel = "'创建班型套餐: ' + (#req?.name ?: '')")
    public R<TrainingPackageVO> create(@Valid @RequestBody TrainingPackageSaveRequest req) {
        return R.ok(packageService.createPackage(SecurityUtils.requireUser(), req));
    }

    @PutMapping("/billing/packages/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    @AuditLog(
            module = "BILLING",
            action = "PACKAGE_UPDATE",
            resourceType = "TRAINING_PACKAGE",
            resourceIdSpel = "#id",
            summarySpel = "'更新班型套餐 #' + #id")
    public R<TrainingPackageVO> update(
            @PathVariable Long id,
            @Valid @RequestBody TrainingPackageSaveRequest req) {
        return R.ok(packageService.updatePackage(SecurityUtils.requireUser(), id, req));
    }

    @PutMapping("/billing/packages/{id}/status")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    @AuditLog(
            module = "BILLING",
            action = "PACKAGE_STATUS",
            resourceType = "TRAINING_PACKAGE",
            resourceIdSpel = "#id",
            summarySpel = "'切换班型套餐状态 #' + #id")
    public R<TrainingPackageVO> updateStatus(
            @PathVariable Long id,
            @RequestParam(required = false) String status,
            @RequestBody(required = false) Map<String, String> body) {
        String effectiveStatus = (status != null && !status.isBlank())
                ? status
                : (body != null ? body.get("status") : null);
        if (effectiveStatus == null || effectiveStatus.isBlank()) {
            throw new BusinessException(400, "请指定目标状态（ACTIVE / INACTIVE）");
        }
        return R.ok(packageService.updatePackageStatus(SecurityUtils.requireUser(), id, effectiveStatus));
    }

    @DeleteMapping("/billing/packages/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    @AuditLog(
            module = "BILLING",
            action = "PACKAGE_DELETE",
            resourceType = "TRAINING_PACKAGE",
            resourceIdSpel = "#id",
            summarySpel = "'删除班型套餐 #' + #id")
    public R<Void> delete(@PathVariable Long id) {
        packageService.deletePackage(SecurityUtils.requireUser(), id);
        return R.ok();
    }
}
