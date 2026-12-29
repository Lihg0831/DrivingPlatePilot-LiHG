package com.jiakao.ydt.controller;

import com.jiakao.ydt.common.R;
import com.jiakao.ydt.dto.CreateInviteCodeRequest;
import com.jiakao.ydt.entity.SysSchoolInviteCode;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.service.SchoolInviteCodeService;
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
 * 驾校教练邀请码管理接口（§3.2 / AC-S1-03）。
 */
@RestController
@RequestMapping("/schools/invite-codes")
@RequiredArgsConstructor
public class SchoolInviteCodeController {

    private final SchoolInviteCodeService inviteCodeService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<List<SysSchoolInviteCode>> list(@RequestParam(required = false) Long schoolId) {
        return R.ok(inviteCodeService.listCodes(SecurityUtils.requireUser(), schoolId));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<SysSchoolInviteCode> create(@Valid @RequestBody(required = false) CreateInviteCodeRequest req) {
        return R.ok(inviteCodeService.createCode(SecurityUtils.requireUser(), req));
    }

    @PutMapping("/{id}/revoke")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<SysSchoolInviteCode> revoke(@PathVariable Long id) {
        return R.ok(inviteCodeService.revokeCode(SecurityUtils.requireUser(), id));
    }
}
