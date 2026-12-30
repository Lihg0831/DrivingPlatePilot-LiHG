package com.jiakao.ydt.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 教练请假与调休申请请求（包 2 §5.2）。
 */
@Data
public class CoachLeaveRequest {
    /** 驾校/管理员代建时必填；教练本人提交可留空 */
    private Long coachId;

    @NotNull
    private LocalDateTime leaveStart;

    @NotNull
    private LocalDateTime leaveEnd;

    @NotBlank
    @Size(max = 255)
    private String reason;
}
