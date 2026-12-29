package com.jiakao.ydt.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 创建驾校教练邀请码请求（支持 expiresAt 或 expireDays/validDays）。
 */
@Data
public class CreateInviteCodeRequest {
    /** ADMIN 必填，SCHOOL 角色自动绑定本校 */
    private Long schoolId;

    @Min(value = 1, message = "最大可用次数至少为 1")
    @Max(value = 500, message = "最大可用次数不能超过 500")
    private Integer maxUses;

    private LocalDateTime expiresAt;

    @JsonAlias({"validDays"})
    @Min(value = 1, message = "有效天数至少为 1 天")
    @Max(value = 365, message = "有效天数不能超过 365 天")
    private Integer expireDays;
}
