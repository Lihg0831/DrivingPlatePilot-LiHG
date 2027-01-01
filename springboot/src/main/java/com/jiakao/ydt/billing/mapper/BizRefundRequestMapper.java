package com.jiakao.ydt.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.billing.entity.BizRefundRequest;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BizRefundRequestMapper extends BaseMapper<BizRefundRequest> {

    @Select("SELECT * FROM biz_refund_request WHERE id = #{id} FOR UPDATE")
    BizRefundRequest selectByIdForUpdate(@Param("id") Long id);

    @Select("SELECT COUNT(*) FROM biz_refund_request "
            + "WHERE payment_tx_id = #{paymentTxId} AND status IN ('PENDING', 'APPROVED', 'REFUNDING', 'REFUNDED')")
    long countActiveByPaymentTxId(@Param("paymentTxId") Long paymentTxId);

    @Select("SELECT COUNT(*) FROM biz_refund_request "
            + "WHERE bill_id = #{billId} AND status IN ('PENDING', 'APPROVED', 'REFUNDING')")
    long countInFlightByBillId(@Param("billId") Long billId);
}
