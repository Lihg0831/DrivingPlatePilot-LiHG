package com.jiakao.ydt.billing.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.billing.dto.RefundCreateRequest;
import com.jiakao.ydt.billing.dto.RefundRequestVO;
import com.jiakao.ydt.billing.dto.RefundReviewRequest;
import com.jiakao.ydt.billing.service.RefundService;
import com.jiakao.ydt.common.R;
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

/**
 * 原路退款申请、审核、失败重试与撤销接口（包 3 §5）。
 */
@RestController
@RequestMapping("/billing/refunds")
@RequiredArgsConstructor
public class RefundController {

    private final RefundService refundService;

    @PostMapping
    @PreAuthorize("hasRole('STUDENT')")
    public R<RefundRequestVO> create(@Valid @RequestBody RefundCreateRequest req) {
        return R.ok(refundService.createRefund(SecurityUtils.requireUser(), req));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL','STUDENT')")
    public R<Page<RefundRequestVO>> list(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long schoolId) {
        return R.ok(refundService.listRefunds(SecurityUtils.requireUser(), status, schoolId, current, size));
    }

    @PutMapping("/{id}/review")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<RefundRequestVO> review(
            @PathVariable Long id,
            @Valid @RequestBody RefundReviewRequest req) {
        return R.ok(refundService.reviewRefund(SecurityUtils.requireUser(), id, req));
    }

    @PostMapping("/{id}/retry")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<RefundRequestVO> retry(@PathVariable Long id) {
        return R.ok(refundService.retryRefund(SecurityUtils.requireUser(), id));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasRole('STUDENT')")
    public R<RefundRequestVO> cancel(@PathVariable Long id) {
        return R.ok(refundService.cancelRefund(SecurityUtils.requireUser(), id));
    }
}
