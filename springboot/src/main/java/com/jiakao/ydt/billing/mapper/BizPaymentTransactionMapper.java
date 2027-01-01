package com.jiakao.ydt.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.billing.entity.BizPaymentTransaction;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface BizPaymentTransactionMapper extends BaseMapper<BizPaymentTransaction> {

    @Select("SELECT * FROM biz_payment_transaction WHERE out_trade_no = #{outTradeNo}")
    BizPaymentTransaction selectByOutTradeNo(@Param("outTradeNo") String outTradeNo);

    @Select("SELECT * FROM biz_payment_transaction WHERE out_trade_no = #{outTradeNo} FOR UPDATE")
    BizPaymentTransaction selectByOutTradeNoForUpdate(@Param("outTradeNo") String outTradeNo);

    @Select("SELECT * FROM biz_payment_transaction WHERE id = #{id} FOR UPDATE")
    BizPaymentTransaction selectByIdForUpdate(@Param("id") Long id);

    @Select("SELECT * FROM biz_payment_transaction "
            + "WHERE bill_id = #{billId} AND status = 'SUCCESS' ORDER BY paid_at DESC, id DESC LIMIT 1")
    BizPaymentTransaction selectLatestSuccessByBillId(@Param("billId") Long billId);

    @Select("SELECT * FROM biz_payment_transaction "
            + "WHERE bill_id = #{billId} AND status IN ('INIT', 'WAIT_BUYER_PAY') ORDER BY id ASC FOR UPDATE")
    List<BizPaymentTransaction> selectOpenByBillIdForUpdate(@Param("billId") Long billId);

    @Select("SELECT * FROM biz_payment_transaction "
            + "WHERE order_id = #{orderId} AND status IN ('INIT', 'WAIT_BUYER_PAY') ORDER BY id ASC FOR UPDATE")
    List<BizPaymentTransaction> selectOpenByOrderIdForUpdate(@Param("orderId") Long orderId);

    @Select("SELECT * FROM biz_payment_transaction "
            + "WHERE status = 'WAIT_BUYER_PAY' AND create_time >= #{since} AND create_time <= #{before} "
            + "ORDER BY create_time ASC LIMIT #{limit}")
    List<BizPaymentTransaction> selectPendingReconcile(
            @Param("since") LocalDateTime since,
            @Param("before") LocalDateTime before,
            @Param("limit") int limit);
}
