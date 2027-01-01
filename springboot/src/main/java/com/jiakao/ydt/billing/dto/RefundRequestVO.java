package com.jiakao.ydt.billing.dto;

import com.jiakao.ydt.billing.entity.BizRefundRequest;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class RefundRequestVO {
    private Long id;
    private String refundNo;
    private Long orderId;
    private String orderNo;
    private Long billId;
    private String billNo;
    private Integer phaseNo;
    private String phaseTitle;
    private Long paymentTxId;
    private String outTradeNo;
    private Long schoolId;
    private String schoolName;
    private Long studentUserId;
    private String studentName;
    private Long transferRequestId;
    private String packageName;
    private BigDecimal refundAmount;
    private String reason;
    private String status;
    private Long reviewerUserId;
    private String reviewerName;
    private String reviewRemark;
    private LocalDateTime reviewedAt;
    private String gatewayRefundNo;
    private LocalDateTime refundedAt;
    private String failureReason;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    public static RefundRequestVO from(BizRefundRequest r) {
        RefundRequestVO vo = new RefundRequestVO();
        vo.setId(r.getId());
        vo.setRefundNo(r.getRefundNo());
        vo.setOrderId(r.getOrderId());
        vo.setBillId(r.getBillId());
        vo.setPaymentTxId(r.getPaymentTxId());
        vo.setSchoolId(r.getSchoolId());
        vo.setStudentUserId(r.getStudentUserId());
        vo.setTransferRequestId(r.getTransferRequestId());
        vo.setRefundAmount(r.getRefundAmount());
        vo.setReason(r.getReason());
        vo.setStatus(r.getStatus());
        vo.setReviewerUserId(r.getReviewerUserId());
        vo.setReviewRemark(r.getReviewRemark());
        vo.setReviewedAt(r.getReviewedAt());
        vo.setGatewayRefundNo(r.getGatewayRefundNo());
        vo.setRefundedAt(r.getRefundedAt());
        vo.setFailureReason(r.getFailureReason());
        vo.setCreateTime(r.getCreateTime());
        vo.setUpdateTime(r.getUpdateTime());
        return vo;
    }
}
