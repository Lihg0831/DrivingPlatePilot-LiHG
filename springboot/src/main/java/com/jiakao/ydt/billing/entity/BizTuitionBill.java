package com.jiakao.ydt.billing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("biz_tuition_bill")
public class BizTuitionBill {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String billNo;
    private Long orderId;
    private Long schoolId;
    private Long studentUserId;
    private Integer phaseNo;
    private String phaseTitle;
    private BigDecimal amount;
    private BigDecimal paidAmount;
    private BigDecimal refundedAmount;
    private LocalDate dueDate;
    private String status;
    private LocalDateTime paidAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
