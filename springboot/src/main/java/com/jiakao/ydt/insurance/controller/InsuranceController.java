package com.jiakao.ydt.insurance.controller;

import com.jiakao.ydt.common.R;
import com.jiakao.ydt.insurance.dto.InsuranceClaimCreateRequest;
import com.jiakao.ydt.insurance.dto.InsuranceClaimReviewRequest;
import com.jiakao.ydt.insurance.dto.InsuranceClaimSubmitRequest;
import com.jiakao.ydt.insurance.dto.InsuranceClaimVO;
import com.jiakao.ydt.insurance.dto.InsurancePolicyCreateRequest;
import com.jiakao.ydt.insurance.dto.InsurancePolicyVO;
import com.jiakao.ydt.insurance.dto.InsuranceQuoteVO;
import com.jiakao.ydt.insurance.dto.MyInsuranceOverviewVO;
import com.jiakao.ydt.insurance.service.InsuranceService;
import com.jiakao.ydt.security.SecurityUtils;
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

import java.util.List;

/**
 * 「不过包赔」考试险询价、投保、理赔提交与审核接口（FEAT-03）。
 */
@RestController
@RequestMapping("/insurance")
@RequiredArgsConstructor
public class InsuranceController {

    private final InsuranceService insuranceService;

    @GetMapping("/quote")
    @PreAuthorize("isAuthenticated()")
    public R<InsuranceQuoteVO> quote(@RequestParam(required = false) String subject) {
        return R.ok(insuranceService.getQuote(SecurityUtils.currentUser(), subject));
    }

    @PostMapping("/policies")
    @PreAuthorize("hasRole('STUDENT')")
    public R<InsurancePolicyVO> createPolicy(@Valid @RequestBody InsurancePolicyCreateRequest req) {
        return R.ok(insuranceService.purchasePolicy(SecurityUtils.requireUser(), req));
    }

    @GetMapping("/policies/my")
    @PreAuthorize("hasRole('STUDENT')")
    public R<MyInsuranceOverviewVO> myPolicies() {
        return R.ok(insuranceService.getMyOverview(SecurityUtils.requireUser()));
    }

    @GetMapping("/claims")
    @PreAuthorize("hasAnyRole('ADMIN','STUDENT')")
    public R<List<InsuranceClaimVO>> listClaims(@RequestParam(required = false) String status) {
        return R.ok(insuranceService.listClaims(SecurityUtils.requireUser(), status));
    }

    @PostMapping("/claims")
    @PreAuthorize("hasRole('STUDENT')")
    public R<InsuranceClaimVO> createClaim(@Valid @RequestBody InsuranceClaimCreateRequest req) {
        return R.ok(insuranceService.createAndSubmitClaim(SecurityUtils.requireUser(), req));
    }

    @PostMapping("/claims/{claimId}/submit")
    @PreAuthorize("hasRole('STUDENT')")
    public R<InsuranceClaimVO> submitClaim(
            @PathVariable Long claimId,
            @Valid @RequestBody InsuranceClaimSubmitRequest req) {
        return R.ok(insuranceService.submitClaim(SecurityUtils.requireUser(), claimId, req));
    }

    @PutMapping("/claims/{claimId}/review")
    @PreAuthorize("hasRole('ADMIN')")
    public R<InsuranceClaimVO> reviewClaim(
            @PathVariable Long claimId,
            @Valid @RequestBody InsuranceClaimReviewRequest req) {
        return R.ok(insuranceService.reviewClaim(SecurityUtils.requireUser(), claimId, req));
    }
}
