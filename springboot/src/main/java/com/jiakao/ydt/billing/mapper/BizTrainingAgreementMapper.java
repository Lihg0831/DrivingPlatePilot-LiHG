package com.jiakao.ydt.billing.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.billing.entity.BizTrainingAgreement;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BizTrainingAgreementMapper extends BaseMapper<BizTrainingAgreement> {

    @Select("SELECT * FROM biz_training_agreement WHERE order_id = #{orderId} LIMIT 1")
    BizTrainingAgreement selectByOrderId(@Param("orderId") Long orderId);
}
