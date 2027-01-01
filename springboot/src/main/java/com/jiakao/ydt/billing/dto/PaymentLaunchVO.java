package com.jiakao.ydt.billing.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class PaymentLaunchVO {
    private String outTradeNo;
    private String orderNo;
    private Long billId;
    private String billNo;
    private Integer phaseNo;
    private String provider;
    private String channel;
    private String payActionType;
    private String payUrl;
    private String formHtml;
    private BigDecimal amount;
    private LocalDateTime expireAt;
}
