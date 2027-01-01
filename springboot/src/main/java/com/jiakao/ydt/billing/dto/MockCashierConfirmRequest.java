package com.jiakao.ydt.billing.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class MockCashierConfirmRequest {
    @NotBlank(message = "交易号不能为空")
    private String outTradeNo;
    @NotNull(message = "支付金额不能为空")
    private BigDecimal amount;
    @NotBlank(message = "支付渠道不能为空")
    private String channel;
    @NotNull(message = "签名过期时间不能为空")
    private Long exp;
    @NotBlank(message = "签名不能为空")
    private String sig;
    /** SUCCESS | FAILED | CANCEL | PENDING */
    @NotBlank(message = "支付结果不能为空")
    private String result;
}
