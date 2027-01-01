package com.jiakao.ydt.billing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("biz_payment_transaction")
public class BizPaymentTransaction {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String outTradeNo;
    private String gatewayTradeNo;
    private Long orderId;
    private Long billId;
    private Long schoolId;
    private Long studentUserId;
    private String provider;
    private String channel;
    private BigDecimal amount;
    private BigDecimal buyerAmount;
    private String status;
    private Integer notifyVerified;
    private String notifyPayload;
    private LocalDateTime lastReconciledAt;
    private String reconcileStatus;
    private LocalDateTime paidAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
