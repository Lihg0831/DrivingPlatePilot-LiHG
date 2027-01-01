package com.jiakao.ydt.billing.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 学费期次账单视图对象。
 */
@Data
public class TuitionBillVO {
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
}
