package com.jiakao.ydt.finops.controller;

import com.jiakao.ydt.common.R;
import com.jiakao.ydt.finops.dto.FinopsConfigUpdateRequest;
import com.jiakao.ydt.finops.dto.FinopsConfigVO;
import com.jiakao.ydt.finops.dto.FinopsOverviewVO;
import com.jiakao.ydt.finops.dto.ModelPricingUpsertRequest;
import com.jiakao.ydt.finops.dto.ModelPricingVO;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理员 AI FinOps 成本治理与智能分级路由控制台接口（SPEC §3.1.5）。
 */
@RestController
@RequestMapping("/admin/ai-finops")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminFinopsController {

    private final FinopsUsageService finopsUsageService;

    @GetMapping("/overview")
    public R<FinopsOverviewVO> overview(@RequestParam(name = "days", defaultValue = "30") int days) {
        return R.ok(finopsUsageService.getOverview(days));
    }

    @PutMapping("/config")
    @AuditLog(
            module = "AI_FINOPS",
            action = "FINOPS_CONFIG_UPDATE",
            resourceType = "FINOPS_CONFIG",
            resourceIdSpel = "'GLOBAL'")
    public R<FinopsConfigVO> updateConfig(
            @AuthenticationPrincipal SecurityUser user,
            @RequestBody FinopsConfigUpdateRequest req) {
        Long adminId = user == null ? null : user.getId();
        return R.ok(finopsUsageService.updateConfig(adminId, req));
    }

    @PutMapping("/pricing")
    @AuditLog(
            module = "AI_FINOPS",
            action = "FINOPS_PRICING_UPSERT",
            resourceType = "MODEL_PRICING",
            resourceIdSpel = "#req?.modelPattern")
    public R<ModelPricingVO> upsertPricing(
            @AuthenticationPrincipal SecurityUser user,
            @RequestBody ModelPricingUpsertRequest req) {
        Long adminId = user == null ? null : user.getId();
        return R.ok(finopsUsageService.upsertPricing(adminId, req));
    }

    @DeleteMapping("/pricing/{id}")
    @AuditLog(
            module = "AI_FINOPS",
            action = "FINOPS_PRICING_DELETE",
            resourceType = "MODEL_PRICING",
            resourceIdSpel = "#id")
    public R<Void> deletePricing(
            @AuthenticationPrincipal SecurityUser user,
            @PathVariable("id") Long id) {
        Long adminId = user == null ? null : user.getId();
        finopsUsageService.deletePricing(adminId, id);
        return R.ok();
    }
}
