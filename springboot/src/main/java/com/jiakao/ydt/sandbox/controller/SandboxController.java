package com.jiakao.ydt.sandbox.controller;

import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.sandbox.dto.DemoSeedResultVO;
import com.jiakao.ydt.sandbox.dto.SandboxResetResultVO;
import com.jiakao.ydt.sandbox.dto.SandboxStatusVO;
import com.jiakao.ydt.sandbox.dto.SandboxSwitchRequest;
import com.jiakao.ydt.sandbox.dto.SandboxSwitchVO;
import com.jiakao.ydt.sandbox.service.SandboxDemoPackageSeeder;
import com.jiakao.ydt.sandbox.service.SandboxResetService;
import com.jiakao.ydt.sandbox.service.SandboxRoleService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import jakarta.validation.Valid;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.lang.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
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
    @Nullable
    private final SandboxDemoPackageSeeder demoPackageSeeder;

    public SandboxController(
            SandboxRoleService sandboxRoleService,
            SandboxResetService sandboxResetService) {
        this(sandboxRoleService, sandboxResetService, null);
    }

    @Autowired
    public SandboxController(
            SandboxRoleService sandboxRoleService,
            SandboxResetService sandboxResetService,
            @Nullable ObjectProvider<SandboxDemoPackageSeeder> demoPackageSeederProvider) {
        this.sandboxRoleService = Objects.requireNonNull(sandboxRoleService, "sandboxRoleService");
        this.sandboxResetService = Objects.requireNonNull(sandboxResetService, "sandboxResetService");
        this.demoPackageSeeder = demoPackageSeederProvider == null ? null : demoPackageSeederProvider.getIfAvailable();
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

    @PostMapping("/seed-demo-packages")
    @PreAuthorize("hasRole('ADMIN')")
    public R<DemoSeedResultVO> seedDemoPackages(
            @RequestParam(defaultValue = "true") boolean includeBaselines) {
        if (demoPackageSeeder == null) {
            throw new BusinessException(503, "演示套餐初始化组件未激活");
        }
        SecurityUser current = SecurityUtils.currentUser();
        Long adminId = current == null ? null : current.getId();
        return R.ok(demoPackageSeeder.seedForExistingSchools(includeBaselines, adminId));
    }
}
