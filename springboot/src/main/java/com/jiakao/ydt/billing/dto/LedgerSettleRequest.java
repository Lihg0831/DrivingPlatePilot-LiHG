package com.jiakao.ydt.billing.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class LedgerSettleRequest {
    private Long schoolId;
    private List<Long> ledgerIds;
    @Size(max = 255, message = "结算备注不能超过 255 字")
    private String settlementRemark;
}
