package com.jiakao.ydt.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 学员换教练或退学申请入参（包 2 §6.1）。
 */
@Data
public class StudentTransferCreateRequest {

    /** CHANGE_COACH / WITHDRAW */
    @NotBlank(message = "请选择申请类型")
    private String requestType;

    /** 目标教练 ID（仅 CHANGE_COACH 必填） */
    private Long toCoachId;

    @NotBlank(message = "请填写申请原因")
    @Size(min = 2, max = 512, message = "申请原因长度须在 2 到 512 字之间")
    private String reason;
}
