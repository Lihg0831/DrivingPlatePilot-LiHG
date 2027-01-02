package com.jiakao.ydt.insurance.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_insurance_claim")
public class BizInsuranceClaim {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String claimNo;
    private Long policyId;
    private Long studentId;
    private Long studentUserId;
    private Long failExamRegId;
    private Long evidenceMediaId;
    private Integer claimCents;
    private String status;
    private Long reviewerUserId;
    private String reviewerNote;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
