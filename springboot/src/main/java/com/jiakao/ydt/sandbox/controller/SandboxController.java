package com.jiakao.ydt.sandbox.controller;

import com.jiakao.ydt.common.R;
import com.jiakao.ydt.sandbox.dto.SandboxResetResultVO;
import com.jiakao.ydt.sandbox.dto.SandboxStatusVO;
import com.jiakao.ydt.sandbox.dto.SandboxSwitchRequest;
import com.jiakao.ydt.sandbox.dto.SandboxSwitchVO;
import com.jiakao.ydt.sandbox.service.SandboxResetService;
import com.jiakao.ydt.sandbox.service.SandboxRoleService;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/**
 * {@code dev/demo} 沙箱控制器（生产 Profile 下完全不注册 Bean，且 {@code SecurityConfig} 拒绝放行）。
 */
@RestController
@RequestMapping("/sandbox")
@Profile({"dev", "demo"})
@ConditionalOnProperty(prefix = "app.sandbox", name = "enabled", havingValue = "true", matchIfMissing = false)
public class SandboxController {

    private final SandboxRoleService sandboxRoleService;
    private final SandboxResetService sandboxResetService;

    public SandboxController(
            SandboxRoleService sandboxRoleService,
            SandboxResetService sandboxResetService) {
        this.sandboxRoleService = Objects.requireNonNull(sandboxRoleService, "sandboxRoleService");
        this.sandboxResetService = Objects.requireNonNull(sandboxResetService, "sandboxResetService");
    }

    @GetMapping("/status")
    public R<SandboxStatusVO> status() {
        return R.ok(sandboxRoleService.getStatus());
    }

    @PostMapping("/switch-role")
    public R<SandboxSwitchVO> switchRole(@Valid @RequestBody SandboxSwitchRequest request) {
        return R.ok(sandboxRoleService.switchRole(request.getRoleCode()));
    }

    @PostMapping("/reset")
    public R<SandboxResetResultVO> reset() {
        return R.ok(sandboxResetService.resetSandbox());
    }
}
