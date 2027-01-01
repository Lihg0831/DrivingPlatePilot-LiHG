package com.jiakao.ydt.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.billing.entity.BizTuitionOrder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface BizTuitionOrderMapper extends BaseMapper<BizTuitionOrder> {

    @Select("SELECT * FROM biz_tuition_order WHERE id = #{id} FOR UPDATE")
    BizTuitionOrder selectByIdForUpdate(@Param("id") Long id);

    @Select("SELECT * FROM biz_tuition_order WHERE order_no = #{orderNo} FOR UPDATE")
    BizTuitionOrder selectByOrderNoForUpdate(@Param("orderNo") String orderNo);

    @Select("SELECT * FROM biz_tuition_order WHERE order_no = #{orderNo}")
    BizTuitionOrder selectByOrderNo(@Param("orderNo") String orderNo);

    @Select("SELECT * FROM biz_tuition_order "
            + "WHERE student_user_id = #{studentUserId} AND status = 'PENDING_PAY' "
            + "AND paid_amount = 0 AND id <> #{excludeOrderId} ORDER BY id ASC FOR UPDATE")
    List<BizTuitionOrder> selectOtherUnpaidOrdersByStudentForUpdate(
            @Param("studentUserId") Long studentUserId,
            @Param("excludeOrderId") Long excludeOrderId);

    @Select("SELECT * FROM biz_tuition_order "
            + "WHERE student_user_id = #{studentUserId} AND school_id = #{schoolId} "
            + "AND status IN ('PENDING_PAY', 'PARTIAL_PAID', 'PAID', 'PARTIAL_REFUNDED') ORDER BY id ASC FOR UPDATE")
    List<BizTuitionOrder> selectActiveOrdersByStudentSchoolForUpdate(
            @Param("studentUserId") Long studentUserId,
            @Param("schoolId") Long schoolId);

    @Select("SELECT * FROM biz_tuition_order "
            + "WHERE status = 'PENDING_PAY' AND paid_amount = 0 "
            + "AND expire_time IS NOT NULL AND expire_time <= #{now} "
            + "ORDER BY id ASC LIMIT #{limit}")
    List<BizTuitionOrder> selectExpiredUnpaidOrders(@Param("now") LocalDateTime now, @Param("limit") int limit);
}
