package com.jiakao.ydt.billing.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class MockCashierInfoVO {
    private String outTradeNo;
    private String orderNo;
    private String billNo;
    private String packageName;
    private String schoolName;
    private Integer phaseNo;
    private String phaseTitle;
    private BigDecimal amount;
    private String channel;
    private String provider;
    private String txStatus;
    private String orderStatus;
    private String billStatus;
    private LocalDateTime expireAt;
    private String returnUrl;
}
