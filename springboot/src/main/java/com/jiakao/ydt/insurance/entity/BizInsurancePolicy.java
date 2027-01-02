package com.jiakao.ydt.insurance.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_insurance_policy")
public class BizInsurancePolicy {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String policyNo;
    private Long studentId;
    private Long studentUserId;
    private Long orderId;
    private Long examRegId;
    private String provider;
    private String subject;
    private Integer premiumCents;
    private Integer coverageCents;
    private String status;
    private String idempotencyKey;
    private LocalDateTime issuedAt;
    private LocalDateTime expiresAt;
    private LocalDateTime createTime;
}
