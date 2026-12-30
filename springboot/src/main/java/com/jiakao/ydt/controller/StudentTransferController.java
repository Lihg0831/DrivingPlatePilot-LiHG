package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.dto.StudentTransferCreateRequest;
import com.jiakao.ydt.dto.StudentTransferHandleRequest;
import com.jiakao.ydt.dto.StudentTransferVO;
import com.jiakao.ydt.security.SecurityUtils;
import com.jiakao.ydt.service.StudentTransferService;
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
 * 学员换教练与退学申请审批接口（包 2 §6.1 / AC-S2-09）。
 */
@RestController
@RequestMapping("/student-transfers")
@RequiredArgsConstructor
public class StudentTransferController {

    private final StudentTransferService transferService;

    @PostMapping
    @PreAuthorize("hasRole('STUDENT')")
    public R<StudentTransferVO> create(@Valid @RequestBody StudentTransferCreateRequest req) {
        return R.ok(transferService.createRequest(SecurityUtils.requireUser(), req));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL','COACH','STUDENT')")
    public R<Page<StudentTransferVO>> list(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String requestType) {
        return R.ok(transferService.listRequests(SecurityUtils.requireUser(), status, requestType, current, size));
    }

    @PutMapping("/{id}/cancel")
    @PreAuthorize("hasRole('STUDENT')")
    public R<StudentTransferVO> cancel(@PathVariable Long id) {
        return R.ok(transferService.cancelRequest(SecurityUtils.requireUser(), id));
    }

    @PutMapping("/{id}/handle")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<StudentTransferVO> handle(
            @PathVariable Long id,
            @RequestBody StudentTransferHandleRequest req) {
        return R.ok(transferService.handleRequest(SecurityUtils.requireUser(), id, req));
    }
}
