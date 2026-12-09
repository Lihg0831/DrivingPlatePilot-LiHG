package com.jiakao.ydt.controller;

import com.jiakao.ydt.agent.observability.AgentObservabilityService;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.dto.observability.AdminAgentRunObservabilityView;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/**
 * 管理员专属 Agent 运行观测只读控制器（SPEC-03 T3-4, FR-03-03, FR-03-09, AC-03-07）。
 */
@RestController
@RequestMapping("/admin/agent-observability")
@PreAuthorize("hasRole('ADMIN')")
public class AdminAgentObservabilityController {

    private final AgentObservabilityService service;

    public AdminAgentObservabilityController(AgentObservabilityService service) {
        this.service = Objects.requireNonNull(service, "service must not be null");
    }

    @GetMapping("/runs/{runId}")
    @PreAuthorize("hasRole('ADMIN')")
    public R<AdminAgentRunObservabilityView> runObservability(@PathVariable Long runId) {
        return R.ok(service.getRunObservability(runId));
    }
}
