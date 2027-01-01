package com.jiakao.ydt.billing.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.billing.dto.LedgerSettleRequest;
import com.jiakao.ydt.billing.dto.LedgerSettleResultVO;
import com.jiakao.ydt.billing.dto.SchoolLedgerEntryVO;
import com.jiakao.ydt.billing.dto.SchoolLedgerSummaryVO;
import com.jiakao.ydt.billing.service.SchoolLedgerService;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.security.SecurityUtils;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 校级虚拟分账台账查询与管理员批量结算接口（包 3 §5）。
 */
@RestController
@RequestMapping("/billing/ledger")
@RequiredArgsConstructor
public class SchoolLedgerController {

    private final SchoolLedgerService schoolLedgerService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<Page<SchoolLedgerEntryVO>> list(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) Long schoolId,
            @RequestParam(required = false) String settlementStatus,
            @RequestParam(required = false) String entryType) {
        return R.ok(schoolLedgerService.listEntries(
                SecurityUtils.requireUser(), schoolId, settlementStatus, entryType, current, size));
    }

    @GetMapping("/summary")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<SchoolLedgerSummaryVO> summary(@RequestParam(required = false) Long schoolId) {
        return R.ok(schoolLedgerService.getSummary(SecurityUtils.requireUser(), schoolId));
    }

    @PostMapping("/settle")
    @PreAuthorize("hasRole('ADMIN')")
    public R<LedgerSettleResultVO> settle(@Valid @RequestBody LedgerSettleRequest req) {
        return R.ok(schoolLedgerService.settle(SecurityUtils.requireUser(), req));
    }
}
