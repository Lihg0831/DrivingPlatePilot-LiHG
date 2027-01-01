package com.jiakao.ydt.billing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("biz_school_ledger")
public class BizSchoolLedger {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String ledgerNo;
    private Long schoolId;
    private Long orderId;
    private Long billId;
    private String entryType;
    private Long refTxId;
    private BigDecimal grossAmount;
    private BigDecimal platformFeeRate;
    private BigDecimal platformFeeAmount;
    private BigDecimal schoolNetAmount;
    private String settlementStatus;
    private String settlementBatchNo;
    private Long settledBy;
    private LocalDateTime settledAt;
    private String settlementRemark;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
