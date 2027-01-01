package com.jiakao.ydt.billing.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class RefundCreateRequest {
    @NotNull(message = "账单编号不能为空")
    private Long billId;
    /** 可选部分退款金额；为空时默认全额退还当前账单剩余可退金额 */
    private BigDecimal refundAmount;
    @NotBlank(message = "请填写退款原因")
    @Size(min = 2, max = 512, message = "退款原因需在 2 到 512 字之间")
    private String reason;
}
