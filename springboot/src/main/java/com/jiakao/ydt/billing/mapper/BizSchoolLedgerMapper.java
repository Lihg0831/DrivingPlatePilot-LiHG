package com.jiakao.ydt.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.billing.entity.BizSchoolLedger;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.util.List;

@Mapper
public interface BizSchoolLedgerMapper extends BaseMapper<BizSchoolLedger> {

    @Select("SELECT * FROM biz_school_ledger "
            + "WHERE school_id = #{schoolId} AND settlement_status = 'PENDING_SETTLEMENT' "
            + "ORDER BY id ASC FOR UPDATE")
    List<BizSchoolLedger> selectPendingBySchoolForUpdate(@Param("schoolId") Long schoolId);

    @Select("<script>"
            + "SELECT * FROM biz_school_ledger WHERE id IN "
            + "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach> "
            + "ORDER BY id ASC FOR UPDATE"
            + "</script>")
    List<BizSchoolLedger> selectByIdsForUpdate(@Param("ids") List<Long> ids);

    @Select("SELECT * FROM biz_school_ledger "
            + "WHERE entry_type = 'TUITION_INCOME' AND ref_tx_id = #{paymentTxId} LIMIT 1")
    BizSchoolLedger selectIncomeByPaymentTxId(@Param("paymentTxId") Long paymentTxId);

    @Select("SELECT COALESCE(SUM(ABS(platform_fee_amount)), 0) FROM biz_school_ledger "
            + "WHERE entry_type = 'REFUND_DEDUCT' AND bill_id = #{billId}")
    BigDecimal sumRefundedFeeByBillId(@Param("billId") Long billId);
}
