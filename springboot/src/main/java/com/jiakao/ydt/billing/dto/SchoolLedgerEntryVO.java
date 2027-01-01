package com.jiakao.ydt.billing.dto;

import com.jiakao.ydt.billing.entity.BizSchoolLedger;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class SchoolLedgerEntryVO {
    private Long id;
    private String ledgerNo;
    private Long schoolId;
    private String schoolName;
    private Long orderId;
    private String orderNo;
    private Long billId;
    private String billNo;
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

    public static SchoolLedgerEntryVO from(BizSchoolLedger e) {
        SchoolLedgerEntryVO vo = new SchoolLedgerEntryVO();
        vo.setId(e.getId());
        vo.setLedgerNo(e.getLedgerNo());
        vo.setSchoolId(e.getSchoolId());
        vo.setOrderId(e.getOrderId());
        vo.setBillId(e.getBillId());
        vo.setEntryType(e.getEntryType());
        vo.setRefTxId(e.getRefTxId());
        vo.setGrossAmount(e.getGrossAmount());
        vo.setPlatformFeeRate(e.getPlatformFeeRate());
        vo.setPlatformFeeAmount(e.getPlatformFeeAmount());
        vo.setSchoolNetAmount(e.getSchoolNetAmount());
        vo.setSettlementStatus(e.getSettlementStatus());
        vo.setSettlementBatchNo(e.getSettlementBatchNo());
        vo.setSettledBy(e.getSettledBy());
        vo.setSettledAt(e.getSettledAt());
        vo.setSettlementRemark(e.getSettlementRemark());
        vo.setCreateTime(e.getCreateTime());
        vo.setUpdateTime(e.getUpdateTime());
        return vo;
    }
}
