package com.jiakao.ydt.sandbox.dto;

import com.jiakao.ydt.dto.UserProfileVO;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SandboxSwitchVO {
    private String roleCode;
    private boolean guest;
    private String token;
    private String refreshToken;
    private UserProfileVO user;
    private String defaultRoute;
}
