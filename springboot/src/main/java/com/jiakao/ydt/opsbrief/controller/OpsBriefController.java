package com.jiakao.ydt.opsbrief.controller;

import com.jiakao.ydt.ai.AiRequestGuard;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.opsbrief.dto.OpsBriefRequest;
import com.jiakao.ydt.opsbrief.dto.OpsBriefVO;
import com.jiakao.ydt.opsbrief.service.OpsBriefService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/**
 * Fact-ID 锚定周/月经营简报接口（#10B，支持 ADMIN 全平台与 SCHOOL 本校）。
 */
@RestController
@RequestMapping("/ai/reports")
public class OpsBriefController {

    private final OpsBriefService opsBriefService;
    private final AiRequestGuard aiRequestGuard;

    public OpsBriefController(
            OpsBriefService opsBriefService,
            AiRequestGuard aiRequestGuard) {
        this.opsBriefService = Objects.requireNonNull(opsBriefService, "opsBriefService");
        this.aiRequestGuard = Objects.requireNonNull(aiRequestGuard, "aiRequestGuard");
    }

    @PostMapping("/brief")
    @PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")
    public R<OpsBriefVO> brief(@RequestBody(required = false) OpsBriefRequest request) {
        SecurityUser user = SecurityUtils.requireUser();
        aiRequestGuard.checkOpsBrief(user);
        return R.ok(opsBriefService.generateBrief(user, request));
    }
}
