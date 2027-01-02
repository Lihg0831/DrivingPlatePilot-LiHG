package com.jiakao.ydt.billing.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 学费订单视图对象（含期次账单与电子协议摘要）。
 */
@Data
public class TuitionOrderVO {
    private Long id;
    private String orderNo;
    private Long schoolId;
    private String schoolName;
    private Long packageId;
    private String packageName;
    private String licenseType;
    private Long coachId;
    private String coachName;
    private Long studentUserId;
    private Long studentId;
    private Long enrollmentId;
    private String applicantName;
    private String phone;
    private String email;
    private String paymentMode;
    private BigDecimal totalAmount;
    private BigDecimal paidAmount;
    private BigDecimal refundedAmount;
    private BigDecimal platformFeeRate;
    private String status;
    private Long agreementId;
    private String agreementNo;
    private Integer autoEnrolled;
    private Integer insuranceSelected;
    private Long insurancePolicyId;
    private String remark;
    private LocalDateTime expireTime;
    private LocalDateTime paidAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    private List<TuitionBillVO> bills;
    private TrainingAgreementVO agreement;
}
