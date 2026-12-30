package com.jiakao.ydt.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 教练请假审批请求（包 2 §5.2）。
 */
@Data
public class CoachLeaveReviewRequest {
    /** APPROVE / REJECT */
    @NotBlank
    private String decision;

    @Size(max = 255)
    private String reviewRemark;
}
