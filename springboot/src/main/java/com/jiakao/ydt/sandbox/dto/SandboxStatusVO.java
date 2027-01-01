package com.jiakao.ydt.sandbox.dto;

import java.util.List;

public record SandboxStatusVO(
        boolean enabled,
        List<String> activeProfiles,
        boolean resetInProgress,
        List<SandboxRoleOptionVO> roles
) {
}
