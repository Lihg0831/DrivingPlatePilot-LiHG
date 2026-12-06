package com.jiakao.ydt.controller;

import com.jiakao.ydt.agent.modelconfig.AgentModelConfigService;
import com.jiakao.ydt.agent.modelconfig.dto.AgentModelOverviewResponse;
import com.jiakao.ydt.agent.modelconfig.dto.AgentModelRevisionPageResponse;
import com.jiakao.ydt.agent.modelconfig.dto.AgentModelTestResult;
import com.jiakao.ydt.agent.modelconfig.dto.SaveAgentModelConfigRequest;
import com.jiakao.ydt.agent.modelconfig.dto.ScopeConfigView;
import com.jiakao.ydt.agent.modelconfig.dto.TestAgentModelRequest;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.security.SecurityUtils;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/**
 * Admin-only endpoints for four-role Agent model configuration management (SPEC-01 §14, §16).
 */
@RestController
@RequestMapping("/admin/ai-agent-models")
@PreAuthorize("hasRole('ADMIN')")
public class AgentModelConfigController {

    private final AgentModelConfigService service;

    public AgentModelConfigController(AgentModelConfigService service) {
        this.service = Objects.requireNonNull(service, "service must not be null");
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public R<AgentModelOverviewResponse> overview() {
        return R.ok(service.overview());
    }

    @PutMapping("/{scope}")
    @PreAuthorize("hasRole('ADMIN')")
    public R<ScopeConfigView> saveRevision(
            @PathVariable String scope,
            @Valid @RequestBody SaveAgentModelConfigRequest request) {
        return R.ok(service.saveRevision(scope, request, SecurityUtils.requireUser()));
    }

    @PostMapping("/{scope}/test")
    @PreAuthorize("hasRole('ADMIN')")
    public R<AgentModelTestResult> testConnection(
            @PathVariable String scope,
            @Valid @RequestBody TestAgentModelRequest request) {
        return R.ok(service.testConnection(scope, request, SecurityUtils.requireUser()));
    }

    @GetMapping("/{scope}/revisions")
    @PreAuthorize("hasRole('ADMIN')")
    public R<AgentModelRevisionPageResponse> revisions(
            @PathVariable String scope,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return R.ok(service.revisions(scope, page, pageSize));
    }
}
