package com.jiakao.ydt.sandbox.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SandboxSwitchRequest {
    @NotBlank(message = "目标角色不能为空")
    private String roleCode;
}
