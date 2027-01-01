package com.jiakao.ydt.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.billing.entity.BizTuitionBill;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface BizTuitionBillMapper extends BaseMapper<BizTuitionBill> {

    @Select("SELECT * FROM biz_tuition_bill WHERE id = #{id} FOR UPDATE")
    BizTuitionBill selectByIdForUpdate(@Param("id") Long id);

    @Select("SELECT * FROM biz_tuition_bill WHERE order_id = #{orderId} ORDER BY phase_no ASC")
    List<BizTuitionBill> selectByOrderId(@Param("orderId") Long orderId);

    @Select("SELECT * FROM biz_tuition_bill WHERE order_id = #{orderId} ORDER BY phase_no ASC FOR UPDATE")
    List<BizTuitionBill> selectByOrderIdForUpdate(@Param("orderId") Long orderId);

    @Select("SELECT * FROM biz_tuition_bill WHERE order_id = #{orderId} AND phase_no = #{phaseNo}")
    BizTuitionBill selectByOrderIdAndPhase(@Param("orderId") Long orderId, @Param("phaseNo") Integer phaseNo);
}
