package com.jiakao.ydt.billing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("biz_refund_request")
public class BizRefundRequest {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String refundNo;
    private Long orderId;
    private Long billId;
    private Long paymentTxId;
    private Long schoolId;
    private Long studentUserId;
    private Long transferRequestId;
    private BigDecimal refundAmount;
    private String reason;
    private String status;
    private Long reviewerUserId;
    private String reviewRemark;
    private LocalDateTime reviewedAt;
    private String gatewayRefundNo;
    private LocalDateTime refundedAt;
    private String failureReason;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
