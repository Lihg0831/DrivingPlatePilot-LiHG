package com.jiakao.ydt.controller;

import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.security.crypto.PiiBackfillService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理员安全治理运维接口（§5.1 / AC-S1-08：存量明文身份证加密迁移）。
 */
@RestController
@RequestMapping("/admin/security")
@RequiredArgsConstructor
public class AdminSecurityController {

    private final PiiBackfillService piiBackfillService;

    @PostMapping("/backfill-pii")
    @PreAuthorize("hasRole('ADMIN')")
    public R<PiiBackfillService.PiiBackfillResultVO> backfillPii(
            @RequestParam(defaultValue = "500") int limit) {
        SecurityUser su = SecurityUtils.requireUser();
        if (!Roles.ADMIN.equals(su.getRoleCode())) {
            throw new BusinessException(403, "仅平台管理员可执行存量 PII 密文回填");
        }
        return R.ok(piiBackfillService.backfillBatch(limit));
    }
}
