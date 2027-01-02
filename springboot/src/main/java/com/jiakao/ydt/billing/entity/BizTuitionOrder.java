package com.jiakao.ydt.billing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("biz_tuition_order")
public class BizTuitionOrder {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String orderNo;
    private Long schoolId;
    private Long packageId;
    private String packageName;
    private String licenseType;
    private Long coachId;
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
    private Integer autoEnrolled;
    private Integer insuranceSelected;
    private Long insurancePolicyId;
    private String remark;
    private LocalDateTime expireTime;
    private LocalDateTime paidAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
